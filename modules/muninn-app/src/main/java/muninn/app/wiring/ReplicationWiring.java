package muninn.app.wiring;

import io.agroal.api.AgroalDataSource;
import io.quarkus.agroal.DataSource;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.inject.Produces;
import jakarta.inject.Singleton;
import muninn.app.config.SourceConfig;
import muninn.core.pipeline.SourceConnection;
import muninn.core.port.SourceInspectorPort;
import muninn.replication.*;

/** Liga as classes Java puro do replication à configuração e aos datasources do Quarkus. */
@ApplicationScoped
public class ReplicationWiring {

    @Produces
    @Singleton
    SourceConnection sourceConnection(SourceConfig c) {
        return new SourceConnection(
                c.host(), c.port(), c.database(), c.user(), c.password(),
                c.slotName(), c.publication(), c.statusInterval());
    }

    @Produces
    @Singleton
    ReplicationConnectionFactory replicationConnectionFactory(SourceConnection source) {
        return new ReplicationConnectionFactory(source);
    }

    @Produces
    @Singleton
    SlotManager slotManager() {
        return new SlotManager();
    }

    @Produces
    @Singleton
    RawMessageHandler rawMessageHandler() {
        return new HexDumpLogger();
    }

    @Produces
    @Singleton
    ReplicationLoop replicationLoop(ReplicationConnectionFactory connections,
                                    SlotManager slots,
                                    RawMessageHandler handler) {
        return new ReplicationLoop(connections, slots, handler);
    }

    @Produces
    @Singleton
    SourceInspectorPort sourceInspector(@DataSource("source") AgroalDataSource dataSource, SourceConnection source) {
        return new PgSourceInspector(dataSource, source.slotName());
    }
}