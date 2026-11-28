package muninn.testkit.oracle;

import org.testcontainers.postgresql.PostgreSQLContainer;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;

/**
 * Slot com o plugin test_decoding, lido pela interface SQL. É de propósito um caminho
 * DIFERENTE do de produção (stream + pgoutput): é a segunda opinião.
 * <p>
 * Não filtra por publicação: traz mudanças de todas as tabelas do banco.
 */
public final class TestDecodingSlot implements AutoCloseable {

    /**
     * Mesmos parâmetros do ADR 0009. Duplicados aqui de propósito: o testkit não depende do
     * módulo de replicação. Se divergirem, a comparação do F1.9 acusa.
     */
    private static final List<String> SESSION_SETTINGS = List.of(
            "SET TimeZone = 'UTC'",
            "SET DateStyle = 'ISO, MDY'",
            "SET IntervalStyle = 'postgres'",
            "SET bytea_output = 'hex'",
            "SET extra_float_digits = 1");

    private final String jdbcUrl;
    private final String user;
    private final String password;
    private final String name;

    private TestDecodingSlot(String jdbcUrl, String user, String password, String name) {
        this.jdbcUrl = jdbcUrl;
        this.user = user;
        this.password = password;
        this.name = name;
    }

    public static TestDecodingSlot create(PostgreSQLContainer pg, String name) {
        TestDecodingSlot slot = new TestDecodingSlot(pg.getJdbcUrl(), pg.getUsername(), pg.getPassword(), name);
        slot.queryForText("SELECT slot_name FROM pg_create_logical_replication_slot(?, 'test_decoding')");
        return slot;
    }

    public String name() {
        return name;
    }

    /** Consome as mudanças pendentes (avança o slot). Uma linha por mensagem. */
    public List<String> changes() {
        return queryForText("SELECT data FROM pg_logical_slot_get_changes(?, NULL, NULL, "
                + "'include-xids', '1', 'skip-empty-xacts', '1')");
    }

    public List<OracleEvent> events() {
        return changes().stream().map(TestDecodingDecoder::parse).toList();
    }

    @Override
    public void close() {
        queryForText("SELECT pg_drop_replication_slot(?)::text");
    }

    private List<String> queryForText(String sql) {
        try (Connection conn = DriverManager.getConnection(jdbcUrl, user, password)) {
            try (Statement st = conn.createStatement()) {
                for (String setting : SESSION_SETTINGS) {
                    st.execute(setting);
                }
            }
            try (PreparedStatement ps = conn.prepareStatement(sql)) {
                ps.setString(1, name);
                try (ResultSet rs = ps.executeQuery()) {
                    List<String> rows = new ArrayList<>();
                    while (rs.next()) {
                        rows.add(rs.getString(1));
                    }
                    return rows;
                }
            }
        } catch (SQLException e) {
            throw new IllegalStateException("Falha no slot test_decoding '" + name + "': " + e.getMessage(), e);
        }
    }
}