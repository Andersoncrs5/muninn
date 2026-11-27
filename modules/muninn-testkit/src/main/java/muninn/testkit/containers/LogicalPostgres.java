package muninn.testkit.containers;

import muninn.core.pipeline.SourceConnection;
import org.testcontainers.postgresql.PostgreSQLContainer;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Duration;

/** Postgres de origem para testes: mesma imagem e mesmas flags do docker-compose. */
public final class LogicalPostgres {

    public static final String IMAGE = "postgres:16-alpine";

    private LogicalPostgres() {
    }

    public static PostgreSQLContainer create() {
        return new PostgreSQLContainer(IMAGE)
                .withDatabaseName("shop")
                .withCommand("postgres",
                        "-c", "wal_level=logical",
                        "-c", "max_replication_slots=10",
                        "-c", "max_wal_senders=10");
    }

    /** O usuário padrão do container é superusuário, então já tem o atributo REPLICATION. */
    public static SourceConnection sourceConnection(PostgreSQLContainer pg, String slotName, String publication) {
        return new SourceConnection(
                pg.getHost(),
                pg.getMappedPort(5432),
                pg.getDatabaseName(),
                pg.getUsername(),
                pg.getPassword(),
                slotName,
                publication,
                Duration.ofSeconds(10));
    }

    /** Executa SQL comum (não replicação) como superusuário. */
    public static void exec(PostgreSQLContainer pg, String... statements) {
        try (Connection conn = DriverManager.getConnection(pg.getJdbcUrl(), pg.getUsername(), pg.getPassword());
             Statement st = conn.createStatement()) {
            for (String sql : statements) {
                st.execute(sql);
            }
        } catch (SQLException e) {
            throw new IllegalStateException("falha ao executar SQL de teste", e);
        }
    }
}