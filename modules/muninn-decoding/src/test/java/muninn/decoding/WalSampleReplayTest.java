package muninn.decoding;

import muninn.core.change.ChangeEvent;
import muninn.core.change.ChangeEvent.Begin;
import muninn.core.change.ChangeEvent.Commit;
import muninn.core.change.ChangeEvent.Delete;
import muninn.core.change.ChangeEvent.Insert;
import muninn.core.change.ChangeEvent.Truncate;
import muninn.core.change.ChangeEvent.Update;
import muninn.core.change.OldImage;
import muninn.core.lsn.Lsn;
import muninn.core.schema.RelationSchema;
import muninn.core.value.ColumnValue;
import muninn.core.value.PgTypes;
import muninn.core.value.UnsupportedTypeException;
import muninn.testkit.walsamples.WalSample;
import muninn.testkit.walsamples.WalSamples;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Decoder contra bytes reais do Postgres 16 (ADR 0010). Sem Docker. */
class WalSampleReplayTest {

    record Replay(WalSample sample, PgOutputDecoder decoder, List<ChangeEvent> events) {

        <T extends ChangeEvent> List<T> all(Class<T> type) {
            return events.stream().filter(type::isInstance).map(type::cast).toList();
        }

        <T extends ChangeEvent> T single(Class<T> type) {
            List<T> found = all(type);
            assertThat(found).as("eventos %s em %s", type.getSimpleName(), sample.scenario()).hasSize(1);
            return found.getFirst();
        }

        List<String> kinds() {
            return events.stream().map(event -> event.getClass().getSimpleName()).toList();
        }
    }

    private static Replay replay(String scenario) {
        WalSample sample = WalSamples.load(scenario);
        PgOutputDecoder decoder = new PgOutputDecoder();
        List<ChangeEvent> events = new ArrayList<>();
        for (WalSample.Message message : sample.messages()) {
            decoder.decode(message.walLsn(), message.buffer()).ifPresent(events::add);
        }
        return new Replay(sample, decoder, events);
    }

    static Stream<String> scenarios() {
        return WalSamples.scenarios(WalSamples.PG16).stream();
    }

    // ------------------------------------------------------ todos os samples

    @ParameterizedTest
    @MethodSource("scenarios")
    void todoSampleDecodificaInteiroETerminaForaDeTransacao(String scenario) {
        Replay replay = replay(scenario);

        assertThat(replay.decoder().inTransaction()).isFalse();
        assertThat(replay.all(Begin.class))
                .isNotEmpty()
                .hasSameSizeAs(replay.all(Commit.class));
    }

    @ParameterizedTest
    @MethodSource("scenarios")
    void lsnDoCabecalhoEZeroSoEmMensagensDeMetadado(String scenario) {
        for (WalSample.Message message : WalSamples.load(scenario).messages()) {
            if (message.type() == 'R' || message.type() == 'Y') {
                assertThat(message.walLsn()).as("%s '%c'", scenario, message.type()).isEqualTo(Lsn.INVALID);
            } else {
                assertThat(message.walLsn().isValid()).as("%s '%c'", scenario, message.type()).isTrue();
            }
        }
    }

    // ------------------------------------------------------ por cenário

    @Test
    void insertSimples() {
        Replay replay = replay("insert-single");

        assertThat(replay.kinds()).containsExactly("Begin", "Insert", "Commit");
        Insert insert = replay.single(Insert.class);
        assertThat(insert.relation().qualifiedName()).isEqualTo("shop.orders");
        assertThat(PgTypes.asString(insert.newRow().get("status"))).isEqualTo("CREATED");
    }

    @Test
    void transacaoComVariasTabelas() {
        Replay replay = replay("multi-table-transaction");

        assertThat(replay.all(Insert.class)).extracting(insert -> insert.relation().name())
                .containsExactly("orders", "order_items", "order_items", "payments");
        Insert payment = replay.all(Insert.class).getLast();
        assertThat(PgTypes.asBigDecimal(payment.newRow().get("amount"))).isEqualTo(new BigDecimal("26.00"));
    }

    @Test
    void relationSoNaPrimeiraTransacaoDaSessao() {
        assertThat(WalSamples.load("two-transactions-same-table").types())
                .containsExactly('B', 'R', 'I', 'C', 'B', 'I', 'C');
    }

    @Test
    void updateSemMudarAChaveNaoTrazImagemAntiga() {
        Update update = replay("update-keeping-key").single(Update.class);

        assertThat(update.oldImage()).isEqualTo(OldImage.NONE);
        assertThat(PgTypes.asString(update.newRow().get("status"))).isEqualTo("CONFIRMED");
    }

    @Test
    void updateMudandoAChaveTrazImagemK() {
        Update update = replay("update-changing-key").single(Update.class);

        OldImage.Key key = (OldImage.Key) update.oldImage();
        assertThat(PgTypes.asLong(key.get("id"))).isEqualTo(1L);
        assertThat(PgTypes.asLong(update.newRow().get("id"))).isEqualTo(2L);
        assertThatThrownBy(() -> key.get("label")).hasMessageContaining("não foi enviada");
    }

    @Test
    void deleteTrazSoAChave() {
        Delete delete = replay("delete").single(Delete.class);

        OldImage.Key key = (OldImage.Key) delete.oldImage();
        assertThat(PgTypes.asLong(key.get("id"))).isEqualTo(1L);
        assertThat(key.row().get("status")).isEqualTo(ColumnValue.NULL); // "não enviado" no protocolo
        assertThatThrownBy(() -> key.get("status")).hasMessageContaining("não foi enviada");
    }

    @Test
    void rollbackNaoAparece() {
        Replay replay = replay("rollback-then-commit");

        assertThat(replay.kinds()).containsExactly("Begin", "Insert", "Commit");
    }

    @Test
    void nullStringVaziaEUtf8() {
        List<Insert> inserts = replay("null-empty-utf8").all(Insert.class);

        assertThat(inserts).hasSize(2);
        assertThat(inserts.get(0).newRow().get("label")).isInstanceOf(ColumnValue.Text.class);
        assertThat(PgTypes.asString(inserts.get(0).newRow().get("label"))).isEmpty();
        assertThat(inserts.get(0).newRow().get("note")).isEqualTo(ColumnValue.NULL);
        assertThat(PgTypes.asString(inserts.get(1).newRow().get("label"))).isEqualTo("Zoë Müller");
        assertThat(PgTypes.asString(inserts.get(1).newRow().get("note"))).isEqualTo("日本語");
    }

    @Test
    void textoRealDosTiposBateComOPgTypes() {
        var row = replay("value-types").single(Insert.class).newRow();

        assertThat(PgTypes.asBigDecimal(row.get("amount"))).isEqualTo(new BigDecimal("12.50"));
        // ADR 0009: inserido como 10:00-03, sai em UTC
        assertThat(((ColumnValue.Text) row.get("at")).raw()).isEqualTo("2026-11-28 13:00:00+00");
        assertThat(PgTypes.asInstant(row.get("at"))).isEqualTo(Instant.parse("2026-11-28T13:00:00Z"));
        assertThat(PgTypes.asBytes(row.get("payload"))).containsExactly(0xCA, 0xFE, 0x00);
        assertThat(PgTypes.asUuid(row.get("ref"))).isEqualTo(UUID.fromString("a0eebc99-9c0b-4ef8-bb6d-6bb9bd380a11"));
        // jsonb normaliza: chaves reordenadas, espaços canônicos
        assertThat(PgTypes.asJson(row.get("doc"))).isEqualTo("{\"a\": [1, 2], \"b\": 2}");
    }

    @Test
    void toastNaoAlteradoChegaComoU() {
        Update update = replay("toast-unchanged").single(Update.class);

        assertThat(update.newRow().get("note")).isEqualTo(ColumnValue.UNCHANGED_TOAST);
        assertThat(PgTypes.asString(update.newRow().get("label"))).isEqualTo("changed");
    }

    @Test
    void truncateComCascade() {
        Truncate truncate = replay("truncate-cascade").single(Truncate.class);

        assertThat(truncate.cascade()).isTrue();
        assertThat(truncate.relations()).extracting(RelationSchema::name).contains("customers", "orders");
    }

    @Test
    void tipoDoUsuarioChegaAntesDaRelationEGanhaNome() {
        Replay replay = replay("enum-type");
        List<Character> types = replay.sample().types();

        assertThat(types.indexOf('Y')).isNotNegative().isLessThan(types.indexOf('R'));
        ColumnValue mood = replay.single(Insert.class).newRow().get("mood");
        assertThat(((ColumnValue.Text) mood).raw()).isEqualTo("happy");
        assertThat(replay.decoder().typeName(((ColumnValue.Text) mood).typeOid())).contains("lab.mood");
        assertThatThrownBy(() -> PgTypes.toJava(mood)).isInstanceOf(UnsupportedTypeException.class);
    }

    @Test
    void alterTableReenviaARelationComOEsquemaNovo() {
        Replay replay = replay("add-column");

        assertThat(replay.sample().types()).containsExactly('B', 'R', 'I', 'C', 'B', 'R', 'I', 'C');
        List<Insert> inserts = replay.all(Insert.class);
        assertThat(inserts.get(0).relation().columns()).hasSize(2);
        assertThat(inserts.get(1).relation().columns()).hasSize(3);
    }
}