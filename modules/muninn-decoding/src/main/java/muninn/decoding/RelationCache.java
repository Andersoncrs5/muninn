package muninn.decoding;

import muninn.core.schema.RelationSchema;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.HashMap;
import java.util.Map;
import java.util.Optional;

/**
 * Known schemas in this stream, by OID.
 * <p>
     * pgoutput sends the Relation the first time the table appears in the session and every
     * invalidation of the relation cache on the server, even without a real schema change.
     * Therefore, the change is detected by content, not by the arrival of the message.
 * <p>
 * No size limit: grows with the number of published tables, not with the volume.
 */
final class RelationCache {

    private static final Logger log = LoggerFactory.getLogger(RelationCache.class);

    private final Map<Long, RelationSchema> byId = new HashMap<>();

    void put(RelationSchema schema) {
        RelationSchema previous = byId.put(schema.relationId(), schema);
        if (previous == null) {
            log.debug("Relação registrada: {} (oid {}, {} colunas)",
                    schema.qualifiedName(), schema.relationId(), schema.columns().size());
        } else if (!previous.equals(schema)) {
            log.info("Esquema de {} mudou (oid {}): {} -> {} colunas",
                    schema.qualifiedName(), schema.relationId(),
                    previous.columns().size(), schema.columns().size());
        }
    }

    Optional<RelationSchema> get(long relationId) {
        return Optional.ofNullable(byId.get(relationId));
    }

    int size() {
        return byId.size();
    }

    void clear() {
        byId.clear();
    }
}