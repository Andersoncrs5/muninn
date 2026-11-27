package muninn.replication;

import lombok.extern.slf4j.Slf4j;
import muninn.core.pipeline.SourceConnection;
import org.postgresql.PGConnection;
import org.postgresql.PGProperty;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.Objects;
import java.util.Properties;

public final class ReplicationConnectionFactory {

    private static final String APPLICATION_NAME = "muninn-replication";
    private static final Logger log = LoggerFactory.getLogger(ReplicationConnectionFactory.class);

    private final SourceConnection source;

    public ReplicationConnectionFactory(SourceConnection source) {
        this.source = Objects.requireNonNull(source, "source");
    }

    public Connection open() throws SQLException {
        Properties props = new Properties();
        PGProperty.USER.set(props, source.user());
        PGProperty.PASSWORD.set(props, source.password());
        PGProperty.REPLICATION.set(props, "database");
        PGProperty.PREFER_QUERY_MODE.set(props, "simple");
        PGProperty.ASSUME_MIN_SERVER_VERSION.set(props, "9.4");
        PGProperty.APPLICATION_NAME.set(props, APPLICATION_NAME);
        PGProperty.TCP_KEEP_ALIVE.set(props, "true");
        PGProperty.CONNECT_TIMEOUT.set(props, "10");

        log.info("Abrindo conexão de replicação: {}", source);
        Connection conn = DriverManager.getConnection(source.jdbcUrl(), props);
        conn.unwrap(PGConnection.class);
        return conn;
    }

    public SourceConnection source() {
        return source;
    }
}