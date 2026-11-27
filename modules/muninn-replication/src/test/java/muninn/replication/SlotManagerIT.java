package muninn.replication;

import muninn.core.error.SourceConfigurationException;
import muninn.testkit.containers.LogicalPostgres;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

import java.sql.Connection;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@Testcontainers
class SlotManagerIT {

    private static final String PUBLICATION = "test_pub";

    @Container
    static final PostgreSQLContainer PG = LogicalPostgres.create();

    private final SlotManager slots = new SlotManager();

    @BeforeAll
    static void schema() {
        LogicalPostgres.exec(PG,
                "CREATE TABLE public.items (id bigint PRIMARY KEY, name text)",
                "CREATE PUBLICATION " + PUBLICATION + " FOR TABLE public.items");
    }

    @AfterEach
    void dropSlots() {
        LogicalPostgres.exec(PG,
                "SELECT pg_drop_replication_slot(slot_name) FROM pg_replication_slots WHERE NOT active");
    }

    @Test
    void criaSlotQuandoNaoExiste() throws Exception {
        var source = LogicalPostgres.sourceConnection(PG, "slot_novo", PUBLICATION);

        try (Connection conn = new ReplicationConnectionFactory(source).open()) {
            SlotStatus status = slots.ensureSlot(conn, source);

            assertThat(status).isInstanceOfSatisfying(SlotStatus.Created.class, created -> {
                assertThat(created.slotName()).isEqualTo("slot_novo");
                assertThat(created.consistentPoint().isValid()).isTrue();
                assertThat(created.snapshotName()).isNotBlank();
            });
        }
    }

    @Test
    void reaproveitaSlotExistente() throws Exception {
        var source = LogicalPostgres.sourceConnection(PG, "slot_reuso", PUBLICATION);
        var factory = new ReplicationConnectionFactory(source);

        try (Connection conn = factory.open()) {
            slots.ensureSlot(conn, source);
        }
        try (Connection conn = factory.open()) {
            SlotStatus status = slots.ensureSlot(conn, source);

            assertThat(status).isInstanceOfSatisfying(SlotStatus.Existing.class, existing -> {
                assertThat(existing.slotName()).isEqualTo("slot_reuso");
                assertThat(existing.confirmedFlushLsn().isValid()).isTrue();
                assertThat(existing.active()).isFalse();
            });
        }
    }

    @Test
    void falhaQuandoPublicationNaoExiste() throws Exception {
        var source = LogicalPostgres.sourceConnection(PG, "slot_sem_pub", "pub_inexistente");

        try (Connection conn = new ReplicationConnectionFactory(source).open()) {
            assertThatThrownBy(() -> slots.ensureSlot(conn, source))
                    .isInstanceOf(SourceConfigurationException.class)
                    .hasMessageContaining("pub_inexistente");
        }
    }

    @Test
    void falhaQuandoSlotUsaOutroPlugin() throws Exception {
        LogicalPostgres.exec(PG, "SELECT pg_create_logical_replication_slot('slot_errado', 'test_decoding')");
        var source = LogicalPostgres.sourceConnection(PG, "slot_errado", PUBLICATION);

        try (Connection conn = new ReplicationConnectionFactory(source).open()) {
            assertThatThrownBy(() -> slots.ensureSlot(conn, source))
                    .isInstanceOf(SourceConfigurationException.class)
                    .hasMessageContaining("test_decoding");
        }
    }

    @Test
    void dropRemoveOSlot() throws Exception {
        var source = LogicalPostgres.sourceConnection(PG, "slot_drop", PUBLICATION);
        var factory = new ReplicationConnectionFactory(source);

        try (Connection conn = factory.open()) {
            slots.ensureSlot(conn, source);
        }
        try (Connection conn = factory.open()) {
            slots.dropSlot(conn, "slot_drop");
        }
        try (Connection conn = factory.open()) {
            assertThat(slots.ensureSlot(conn, source)).isInstanceOf(SlotStatus.Created.class);
        }
    }
}