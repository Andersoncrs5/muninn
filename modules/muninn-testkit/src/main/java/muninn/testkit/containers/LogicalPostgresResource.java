package muninn.testkit.containers;

import io.quarkus.test.common.QuarkusTestResourceLifecycleManager;
import org.testcontainers.postgresql.PostgreSQLContainer;

import java.util.Map;

public class LogicalPostgresResource implements QuarkusTestResourceLifecycleManager {

    public static final String PUBLICATION = "muninn_pub";
    public static final String SLOT = "muninn_slot";

    private PostgreSQLContainer pg;

    @Override
    public Map<String, String> start() {
        pg = LogicalPostgres.create();
        pg.start();
        LogicalPostgres.exec(pg,
                "CREATE TABLE public.items (id bigint PRIMARY KEY, name text)",
                "CREATE PUBLICATION " + PUBLICATION + " FOR TABLE public.items");

        return Map.of(
                "muninn.source.host", pg.getHost(),
                "muninn.source.port", String.valueOf(pg.getMappedPort(5432)),
                "muninn.source.database", pg.getDatabaseName(),
                "muninn.source.user", pg.getUsername(),
                "muninn.source.password", pg.getPassword(),
                "muninn.source.publication", PUBLICATION,
                "muninn.source.slot-name", SLOT);
    }

    @Override
    public void stop() {
        if (pg != null) {
            pg.stop();
        }
    }
}