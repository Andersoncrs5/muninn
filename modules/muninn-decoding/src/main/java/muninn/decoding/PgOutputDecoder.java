package muninn.decoding;

import muninn.core.change.ChangeEvent;
import muninn.core.change.ChangeEvent.Begin;
import muninn.core.change.ChangeEvent.Commit;
import muninn.core.lsn.Lsn;
import muninn.core.schema.RelationSchema;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.ByteBuffer;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * Decodes pgoutput messages (v1 protocol) into {@link ChangeEvent}.
 * <p>
     * STATEFUL: tracks the open transaction (and, from F1.4 onwards, the relationship cache).
     * One instance per stream (ADR 0008); not thread-safe. On reconnection, call {@link #reset()}:
     * Postgres resends entire transactions from Begin.
 * <p>
 * Returns {@link Optional#empty()} for metadata messages that did not see an event.
 */
public final class PgOutputDecoder {

    private static final char UNKNOWN = '?';
    private static final Logger log = LoggerFactory.getLogger(PgOutputDecoder.class);
    private final RelationCache relations = new RelationCache();
    private final Map<Integer, String> typeNames = new HashMap<>();

    private Begin openTransaction;


    public Optional<ChangeEvent> decode(Lsn walLsn, ByteBuffer payload) {
        Objects.requireNonNull(walLsn, "walLsn");
        Objects.requireNonNull(payload, "payload");

        MessageReader reader = MessageReader.of(payload);
        char code = UNKNOWN;
        try {
            code = reader.readType();
            return dispatch(code, walLsn, reader);
        } catch (MalformedMessageException | IllegalArgumentException e) {
            throw new DecodingException(code, walLsn,
                    e.getMessage() + " (payload de " + payload.remaining() + " bytes)", e);
        }
    }

    public boolean inTransaction() {
        return openTransaction != null;
    }

    public Optional<Begin> openTransaction() {
        return Optional.ofNullable(openTransaction);
    }

    public void reset() {
        openTransaction = null;
        relations.clear();
        typeNames.clear();
    }

    public Optional<RelationSchema> relation(long relationId) {
        return relations.get(relationId);
    }

    public int knownRelations() {
        return relations.size();
    }

    // ---------------------------------------------------------------- internos

    private Optional<ChangeEvent> dispatch(char code, Lsn walLsn, MessageReader reader) {
        MessageType type = MessageType.fromCode(code)
                .orElseThrow(() -> new DecodingException(code, walLsn, "tipo de mensagem desconhecido", null));

        return switch (type) {
            case BEGIN -> {
                Begin begin = TransactionMessages.readBegin(reader);
                reader.expectEnd();
                yield Optional.of(open(begin, walLsn));
            }
            case COMMIT -> {
                Commit commit = TransactionMessages.readCommit(reader);
                reader.expectEnd();
                yield Optional.of(close(commit, walLsn));
            }
            case RELATION -> {
                RelationSchema schema = RelationMessages.readRelation(reader);
                reader.expectEnd();
                relations.put(schema);
                yield Optional.empty();
            }
            case INSERT -> {
                requireTransaction(code, walLsn);
                var insert = RowMessages.readInsert(reader, id -> requireRelation(id, code, walLsn));
                reader.expectEnd();
                yield Optional.of(insert);
            }
            case UPDATE -> {
                requireTransaction(code, walLsn);
                var update = RowMessages.readUpdate(reader, id -> requireRelation(id, code, walLsn));
                reader.expectEnd();
                yield Optional.of(update);
            }
            case DELETE -> {
                requireTransaction(code, walLsn);
                var delete = RowMessages.readDelete(reader, id -> requireRelation(id, code, walLsn));
                reader.expectEnd();
                yield Optional.of(delete);
            }

            case TRUNCATE -> {
                requireTransaction(code, walLsn);
                var truncate = RowMessages.readTruncate(reader, id -> requireRelation(id, code, walLsn));
                reader.expectEnd();
                yield Optional.of(truncate);
            }
            case ORIGIN -> {
                requireTransaction(code, walLsn);
                var origin = MetadataMessages.readOrigin(reader);
                reader.expectEnd();
                log.debug("Transação da xid {} veio da origem '{}' (commit remoto em {})",
                        openTransaction.xid(), origin.name(), origin.originCommitLsn());
                yield Optional.empty();
            }
            case TYPE -> {
                var typea = MetadataMessages.readType(reader);
                reader.expectEnd();
                typeNames.put(typea.oid(), typea.qualifiedName());
                yield Optional.empty();
            }
        };
    }

    private Begin open(Begin begin, Lsn walLsn) {
        if (openTransaction != null) {
            throw new DecodingException(MessageType.BEGIN.code(), walLsn,
                    "Begin da xid " + begin.xid() + " com a xid " + openTransaction.xid() + " ainda aberta", null);
        }
        openTransaction = begin;
        return begin;
    }

    private Commit close(Commit commit, Lsn walLsn) {
        if (openTransaction == null) {
            throw new DecodingException(MessageType.COMMIT.code(), walLsn,
                    "Commit em " + commit.commitLsn() + " sem Begin", null);
        }
        if (!commit.commitLsn().equals(openTransaction.finalLsn())) {
            throw new DecodingException(MessageType.COMMIT.code(), walLsn,
                    "commit_lsn " + commit.commitLsn() + " difere do final_lsn " + openTransaction.finalLsn()
                            + " do Begin da xid " + openTransaction.xid(), null);
        }
        openTransaction = null;
        return commit;
    }

    private void requireTransaction(char code, Lsn walLsn) {
        if (openTransaction == null) {
            throw new DecodingException(code, walLsn,
                    "mudança de linha fora de transação: não haveria commit_lsn para confirmá-la", null);
        }
    }

    private RelationSchema requireRelation(long relationId, char code, Lsn walLsn) {
        return relations.get(relationId).orElseThrow(() -> new DecodingException(code, walLsn,
                "relação oid " + relationId + " sem mensagem Relation anterior neste stream", null));
    }

    public Optional<String> typeName(int typeOid) {
        return Optional.ofNullable(typeNames.get(typeOid));
    }
}