package muninn.replication;

import muninn.testkit.containers.LogicalPostgres;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.Statement;
import java.time.Duration;
import java.util.List;
import java.util.TimeZone;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

@Testcontainers
class ReplicationConnectionFactoryIT {

    private static final String PUBLICATION = "tz_pub";

    @Container
    static final PostgreSQLContainer PG = LogicalPostgres.create();

    private ReplicationLoop loop;

    @BeforeAll
    static void schema() {
        LogicalPostgres.exec(PG,
                "CREATE TABLE public.events (id bigint PRIMARY KEY, at timestamptz NOT NULL)",
                "CREATE PUBLICATION " + PUBLICATION + " FOR TABLE public.events");
    }

    @AfterEach
    void cleanup() throws Exception {
        if (loop != null) {
            loop.stop(Duration.ofSeconds(5));
        }
        LogicalPostgres.exec(PG,
                "SELECT pg_drop_replication_slot(slot_name) FROM pg_replication_slots WHERE NOT active");
    }

    @Test
    void fixaOsParametrosDeSaidaDaSessao() throws Exception {
        var source = LogicalPostgres.sourceConnection(PG, "slot_settings", PUBLICATION);

        try (Connection conn = new ReplicationConnectionFactory(source).open()) {
            assertThat(show(conn, "TimeZone")).isEqualTo("UTC");
            assertThat(show(conn, "DateStyle")).isEqualTo("ISO, MDY");
            assertThat(show(conn, "IntervalStyle")).isEqualTo("postgres");
            assertThat(show(conn, "bytea_output")).isEqualTo("hex");
            assertThat(show(conn, "extra_float_digits")).isEqualTo("1");
        }
    }

    @Test
    void timestamptzNoStreamSaiEmUtcIndependenteDoFusoDaJvm() throws Exception {
        TimeZone original = TimeZone.getDefault();
        TimeZone.setDefault(TimeZone.getTimeZone("America/Sao_Paulo"));   // o pgjdbc enviaria -03
        try {
            List<String> payloads = new CopyOnWriteArrayList<>();
            var source = LogicalPostgres.sourceConnection(PG, "slot_tz", PUBLICATION);
            loop = new ReplicationLoop(new ReplicationConnectionFactory(source), new SlotManager(),
                    (lsn, payload) -> {
                        byte[] bytes = new byte[payload.remaining()];
                        payload.duplicate().get(bytes);
                        payloads.add(new String(bytes, StandardCharsets.UTF_8));
                    });
            loop.start();
            assertThat(loop.awaitStreaming(Duration.ofSeconds(10))).isTrue();

            LogicalPostgres.exec(PG,
                    "INSERT INTO public.events (id, at) VALUES (1, '2026-11-28 10:00:00-03')");

            await().atMost(Duration.ofSeconds(10)).untilAsserted(() ->
                    assertThat(payloads).anyMatch(p -> p.contains("2026-11-28 13:00:00+00")));
        } finally {
            TimeZone.setDefault(original);
        }
    }

    private static String show(Connection conn, String parameter) throws Exception {
        try (Statement st = conn.createStatement();
             ResultSet rs = st.executeQuery("SHOW " + parameter)) {
            rs.next();
            return rs.getString(1);
        }
    }
}