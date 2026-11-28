package muninn.testkit.oracle;

import muninn.testkit.containers.LogicalPostgres;
import muninn.testkit.oracle.OracleEvent.Begin;
import muninn.testkit.oracle.OracleEvent.Change;
import muninn.testkit.oracle.OracleEvent.Commit;
import muninn.testkit.oracle.OracleEvent.Field;
import muninn.testkit.oracle.OracleEvent.Operation;
import muninn.testkit.oracle.OracleEvent.Truncate;
import muninn.testkit.oracle.OracleEvent.Value;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

@Testcontainers
class TestDecodingDecoderIT {

    @Container
    static final PostgreSQLContainer PG = LogicalPostgres.create();

    @BeforeAll
    static void schema() {
        LogicalPostgres.exec(PG,
                "CREATE TABLE public.t (id bigint PRIMARY KEY, name text, flag boolean, "
                        + "amount numeric(12,2), note text)",
                "ALTER TABLE public.t ALTER COLUMN note SET STORAGE EXTERNAL",
                "CREATE TABLE public.full_t (id bigint PRIMARY KEY, v text)",
                "ALTER TABLE public.full_t REPLICA IDENTITY FULL");
    }

    @Test
    void parseiaASaidaRealDoTestDecoding() {
        try (TestDecodingSlot slot = TestDecodingSlot.create(PG, "oracle_it")) {
            LogicalPostgres.exec(PG,
                    "INSERT INTO public.t VALUES (1, 'O''Brien', true, 12.50, repeat('x', 4000))",
                    "UPDATE public.t SET flag = false WHERE id = 1",
                    "UPDATE public.t SET id = 2 WHERE id = 1",
                    "DELETE FROM public.t WHERE id = 2",
                    "INSERT INTO public.full_t VALUES (1, NULL)",
                    "DELETE FROM public.full_t WHERE id = 1",
                    "TRUNCATE public.t, public.full_t RESTART IDENTITY CASCADE");

            List<OracleEvent> events = slot.events();

            // 7 comandos em autocommit: 7 transações
            assertThat(events.stream().filter(Begin.class::isInstance)).hasSize(7);
            assertThat(events.stream().filter(Commit.class::isInstance)).hasSize(7);
            assertThat(((Begin) events.getFirst()).xid()).isPresent();

            List<Change> changes = events.stream()
                    .filter(Change.class::isInstance).map(Change.class::cast).toList();
            assertThat(changes).extracting(Change::operation).containsExactly(
                    Operation.INSERT, Operation.UPDATE, Operation.UPDATE, Operation.DELETE,
                    Operation.INSERT, Operation.DELETE);

            Change insert = changes.get(0);
            assertThat(insert.table()).isEqualTo("public.t");
            assertThat(insert.newField("name").orElseThrow().value()).isEqualTo(new Value.Literal("O'Brien", true));
            assertThat(insert.newField("flag").orElseThrow().value()).isEqualTo(new Value.Literal("true", false));
            assertThat(insert.newField("amount").orElseThrow().value()).isEqualTo(new Value.Literal("12.50", false));
            assertThat(insert.newField("amount").orElseThrow().type()).startsWith("numeric");

            Change toast = changes.get(1);
            assertThat(toast.oldKey()).isEmpty();
            assertThat(toast.newField("note").orElseThrow().value()).isEqualTo(Value.UNCHANGED_TOAST);

            Change keyChange = changes.get(2);
            assertThat(keyChange.oldKey()).extracting(Field::column).containsExactly("id");
            assertThat(keyChange.newField("id").orElseThrow().value()).isEqualTo(new Value.Literal("2", false));

            Change delete = changes.get(3);
            assertThat(delete.oldKey()).extracting(Field::column).containsExactly("id");

            // REPLICA IDENTITY FULL com coluna NULL: o test_decoding omite a NULL no old-key
            Change fullDelete = changes.get(5);
            assertThat(fullDelete.table()).isEqualTo("public.full_t");
            assertThat(fullDelete.oldKey()).extracting(Field::column).containsExactly("id");

            Truncate truncate = events.stream().filter(Truncate.class::isInstance)
                    .map(Truncate.class::cast).findFirst().orElseThrow();
            assertThat(truncate.tables()).containsExactlyInAnyOrder("public.t", "public.full_t");
            assertThat(truncate.cascade()).isTrue();
            assertThat(truncate.restartIdentity()).isTrue();
        }
    }
}