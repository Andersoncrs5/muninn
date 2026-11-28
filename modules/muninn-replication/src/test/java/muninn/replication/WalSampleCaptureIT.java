package muninn.replication;

import muninn.core.lsn.Lsn;
import muninn.testkit.containers.LogicalPostgres;
import muninn.testkit.walsamples.WalSample;
import muninn.testkit.walsamples.WalSample.Message;
import muninn.testkit.walsamples.WalSamples;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.OptionalInt;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

/**
 * Captura os wal-samples (ADR 0010). Manual: só roda com -Dmuninn.walsamples.capture=true.
 * Grava em muninn-testkit/src/main/resources/wal-samples/pg16 (ou -Dmuninn.walsamples.dir).
 */
@Testcontainers
@EnabledIfSystemProperty(named = "muninn.walsamples.capture", matches = "true")
class WalSampleCaptureIT {

    private static final String PUBLICATION = "sample_pub";
    private static final Path SCHEMA = Path.of("../../ops/compose/postgres/source-init/01-schema.sql");
    private static final Path OUTPUT = Path.of(System.getProperty("muninn.walsamples.dir",
            "../muninn-testkit/src/main/resources/wal-samples/" + WalSamples.PG16));

    @Container
    static final PostgreSQLContainer PG = LogicalPostgres.create();

    // ------------------------------------------------------------ cenários

    record Step(boolean commit, List<String> statements) {
    }

    record Scenario(String name, String description, List<String> setup, List<Step> steps) {
    }

    private static Step tx(String... sql) {
        return new Step(true, List.of(sql));
    }

    private static Step rolledBack(String... sql) {
        return new Step(false, List.of(sql));
    }

    private static final String RESET =
            "TRUNCATE shop.customers, lab.samples, lab.tagged RESTART IDENTITY CASCADE";
    private static final String CUSTOMER =
            "INSERT INTO shop.customers (name, email) VALUES ('Zoë Müller', 'zoe@example.com')";
    private static final String ORDER =
            "INSERT INTO shop.orders (customer_id, status) VALUES (1, 'CREATED')";

    private static final List<Scenario> SCENARIOS = List.of(
            new Scenario("insert-single", "Um insert numa transação",
                    List.of(RESET, CUSTOMER),
                    List.of(tx(ORDER))),
            new Scenario("multi-table-transaction", "Pedido, itens e pagamento na mesma transação",
                    List.of(RESET, CUSTOMER),
                    List.of(tx(ORDER,
                            "INSERT INTO shop.order_items (order_id, product_sku, quantity, unit_price) VALUES (1, 'SKU-1', 2, 10.50), (1, 'SKU-2', 1, 5.00)",
                            "INSERT INTO shop.payments (order_id, amount, status) VALUES (1, 26.00, 'PENDING')"))),
            new Scenario("two-transactions-same-table", "Relation enviada só na primeira transação da sessão",
                    List.of(RESET, CUSTOMER),
                    List.of(tx(ORDER), tx(ORDER))),
            new Scenario("update-keeping-key", "Update sem mudar a PK: sem imagem antiga",
                    List.of(RESET, CUSTOMER, ORDER),
                    List.of(tx("UPDATE shop.orders SET status = 'CONFIRMED' WHERE id = 1"))),
            new Scenario("update-changing-key", "Update mudando a PK: imagem K",
                    List.of(RESET, "INSERT INTO lab.samples (id, label) VALUES (1, 'a')"),
                    List.of(tx("UPDATE lab.samples SET id = 2 WHERE id = 1"))),
            new Scenario("delete", "Delete: imagem K com não-chaves ausentes",
                    List.of(RESET, CUSTOMER, ORDER),
                    List.of(tx("DELETE FROM shop.orders WHERE id = 1"))),
            new Scenario("rollback-then-commit", "Transação desfeita não aparece no stream",
                    List.of(RESET, CUSTOMER),
                    List.of(rolledBack(ORDER), tx(ORDER))),
            new Scenario("null-empty-utf8", "NULL, string vazia e UTF-8 multibyte",
                    List.of(RESET),
                    List.of(tx("INSERT INTO lab.samples (id, label, note) VALUES (1, '', NULL), (2, 'Zoë Müller', '日本語')"))),
            new Scenario("value-types", "Texto real de numeric, timestamptz, bytea, uuid e jsonb",
                    List.of(RESET),
                    List.of(tx("INSERT INTO lab.samples (id, label, amount, at, payload, ref, doc) VALUES "
                            + "(1, 'types', 12.50, '2026-11-28 10:00:00-03', '\\xcafe00', "
                            + "'a0eebc99-9c0b-4ef8-bb6d-6bb9bd380a11', '{\"b\": 2, \"a\": [1, 2]}')"))),
            new Scenario("toast-unchanged", "Update sem tocar em coluna TOAST: valor 'u'",
                    List.of(RESET, "INSERT INTO lab.samples (id, label, note) VALUES (1, 'big', repeat('x', 4000))"),
                    List.of(tx("UPDATE lab.samples SET label = 'changed' WHERE id = 1"))),
            new Scenario("truncate-cascade", "TRUNCATE com CASCADE nas tabelas do pedido",
                    List.of(RESET, CUSTOMER, ORDER),
                    List.of(tx("TRUNCATE shop.customers CASCADE"))),
            new Scenario("enum-type", "Coluna de tipo do usuário: mensagem Type antes da Relation",
                    List.of(RESET),
                    List.of(tx("INSERT INTO lab.tagged (id, mood) VALUES (1, 'happy')"))),
            new Scenario("add-column", "ALTER TABLE entre dois inserts: Relation reenviada",
                    List.of("DROP TABLE IF EXISTS lab.evolving",
                            "CREATE TABLE lab.evolving (id bigint PRIMARY KEY, name text)"),
                    List.of(tx("INSERT INTO lab.evolving (id, name) VALUES (1, 'a')"),
                            tx("ALTER TABLE lab.evolving ADD COLUMN note text"),
                            tx("INSERT INTO lab.evolving (id, name, note) VALUES (2, 'b', 'c')"))));

    // ---------------------------------------------------------------- setup

    @BeforeAll
    static void schema() throws Exception {
        LogicalPostgres.exec(PG, Files.readString(SCHEMA));
        LogicalPostgres.exec(PG,
                "CREATE SCHEMA lab",
                "CREATE TYPE lab.mood AS ENUM ('happy', 'sad')",
                "CREATE TABLE lab.samples (id bigint PRIMARY KEY, label text, amount numeric(12,2), "
                        + "at timestamptz, payload bytea, ref uuid, doc jsonb, note text)",
                // sem compressão: 4000 'x' vão para a tabela TOAST em vez de comprimir inline
                "ALTER TABLE lab.samples ALTER COLUMN note SET STORAGE EXTERNAL",
                "CREATE TABLE lab.tagged (id bigint PRIMARY KEY, mood lab.mood NOT NULL)",
                "CREATE TABLE lab.marker (id bigserial PRIMARY KEY, scenario text NOT NULL)",
                // por schema: tabelas criadas depois (lab.evolving) entram sozinhas
                "CREATE PUBLICATION " + PUBLICATION + " FOR TABLES IN SCHEMA shop, lab");
    }

    // ---------------------------------------------------------------- captura

    @Test
    void capturaTodosOsCenarios() throws Exception {
        String version = query("SHOW server_version");
        assertThat(version).as("diretório de saída é pg16").startsWith("16");

        List<WalSample> samples = new ArrayList<>();
        for (int i = 0; i < SCENARIOS.size(); i++) {
            samples.add(capture(SCENARIOS.get(i), "wal_sample_" + i, version));
        }

        WalSamples.write(OUTPUT, samples);
        System.out.println("WAL samples gravados em " + OUTPUT.toAbsolutePath().normalize());

        assertThat(samples).allSatisfy(sample ->
                assertThat(sample.messages()).as(sample.scenario()).isNotEmpty());
    }

    private WalSample capture(Scenario scenario, String slot, String version) throws Exception {
        LogicalPostgres.exec(PG, scenario.setup().toArray(String[]::new));

        List<Message> captured = new CopyOnWriteArrayList<>();
        var source = LogicalPostgres.sourceConnection(PG, slot, PUBLICATION);
        var loop = new ReplicationLoop(new ReplicationConnectionFactory(source), new SlotManager(),
                (walLsn, payload) -> {
                    byte[] bytes = new byte[payload.remaining()];
                    payload.duplicate().get(bytes);
                    captured.add(new Message(walLsn, bytes));
                });

        loop.start();
        try {
            assertThat(loop.awaitStreaming(Duration.ofSeconds(10))).isTrue();
            run(scenario.steps());

            String marker = "sentinel:" + scenario.name();
            LogicalPostgres.exec(PG, "INSERT INTO lab.marker (scenario) VALUES ('" + marker + "')");
            int sentinelBegin = await().atMost(Duration.ofSeconds(30))
                    .until(() -> sentinelBegin(captured, marker), OptionalInt::isPresent)
                    .getAsInt();

            return new WalSample(metadata(scenario, version), sqlLines(scenario.steps()),
                    List.copyOf(captured.subList(0, sentinelBegin)));
        } finally {
            loop.stop(Duration.ofSeconds(5));
            dropSlot(slot);
        }
    }

    /** Índice do Begin da transação sentinela, quando o Insert e o Commit dela já chegaram. */
    private static OptionalInt sentinelBegin(List<Message> messages, String marker) {
        List<Message> snapshot = List.copyOf(messages);
        byte[] needle = marker.getBytes(StandardCharsets.UTF_8);
        for (int i = 0; i < snapshot.size(); i++) {
            if (snapshot.get(i).type() == 'I' && contains(snapshot.get(i).payload(), needle)) {
                boolean committed = snapshot.subList(i + 1, snapshot.size()).stream()
                        .anyMatch(m -> m.type() == 'C');
                if (!committed) {
                    return OptionalInt.empty();
                }
                for (int b = i; b >= 0; b--) {
                    if (snapshot.get(b).type() == 'B') {
                        return OptionalInt.of(b);
                    }
                }
                throw new IllegalStateException("Insert da sentinela sem Begin antes dele");
            }
        }
        return OptionalInt.empty();
    }

    private static boolean contains(byte[] haystack, byte[] needle) {
        outer:
        for (int i = 0; i <= haystack.length - needle.length; i++) {
            for (int j = 0; j < needle.length; j++) {
                if (haystack[i + j] != needle[j]) {
                    continue outer;
                }
            }
            return true;
        }
        return false;
    }

    // ---------------------------------------------------------------- SQL

    private static void run(List<Step> steps) throws SQLException {
        try (Connection conn = DriverManager.getConnection(PG.getJdbcUrl(), PG.getUsername(), PG.getPassword())) {
            conn.setAutoCommit(false);
            for (Step step : steps) {
                try (Statement st = conn.createStatement()) {
                    for (String sql : step.statements()) {
                        st.execute(sql);
                    }
                }
                if (step.commit()) {
                    conn.commit();
                } else {
                    conn.rollback();
                }
            }
        }
    }

    private static String query(String sql) throws SQLException {
        try (Connection conn = DriverManager.getConnection(PG.getJdbcUrl(), PG.getUsername(), PG.getPassword());
             Statement st = conn.createStatement();
             ResultSet rs = st.executeQuery(sql)) {
            rs.next();
            return rs.getString(1);
        }
    }

    private static void dropSlot(String slot) {
        // o slot pode continuar ativo por alguns instantes depois do stop
        await().atMost(Duration.ofSeconds(10)).ignoreExceptions().untilAsserted(() ->
                LogicalPostgres.exec(PG, "SELECT pg_drop_replication_slot('" + slot + "')"));
    }

    private static Map<String, String> metadata(Scenario scenario, String version) {
        Map<String, String> metadata = new LinkedHashMap<>();
        metadata.put("scenario", scenario.name());
        metadata.put("description", scenario.description());
        metadata.put("postgres", version);
        metadata.put("captured", Instant.now().truncatedTo(ChronoUnit.SECONDS).toString());
        metadata.put("stream", "pgoutput proto_version=1; session settings per ADR 0009");
        return metadata;
    }

    private static List<String> sqlLines(List<Step> steps) {
        List<String> lines = new ArrayList<>();
        for (Step step : steps) {
            lines.add("BEGIN");
            lines.addAll(step.statements());
            lines.add(step.commit() ? "COMMIT" : "ROLLBACK");
        }
        return lines;
    }
}