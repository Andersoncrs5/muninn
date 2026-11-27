package muninn.replication;

import lombok.extern.slf4j.Slf4j;
import muninn.core.error.SourceConfigurationException;
import muninn.core.lsn.Lsn;
import muninn.core.pipeline.SourceConnection;
import org.postgresql.PGConnection;
import org.postgresql.replication.LogSequenceNumber;
import org.postgresql.replication.ReplicationSlotInfo;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.Optional;

public final class SlotManager {

    static final String OUTPUT_PLUGIN = "pgoutput";
    private static final String SQLSTATE_DUPLICATE_OBJECT = "42710";
    private static final Logger log = LoggerFactory.getLogger(SlotManager.class);

    public SlotStatus ensureSlot(Connection conn, SourceConnection source) throws SQLException {
        verifyWalLevel(conn);
        verifyPublication(conn, source.publication());

        Optional<SlotStatus.Existing> existing = findSlot(conn, source);
        if (existing.isPresent()) {
            log.info("Slot '{}' já existe; confirmed_flush_lsn={}, active={}",
                    source.slotName(), existing.get().confirmedFlushLsn(), existing.get().active());
            return existing.get();
        }

        try {
            return create(conn, source.slotName());
        } catch (SQLException e) {
            if (SQLSTATE_DUPLICATE_OBJECT.equals(e.getSQLState())) {
                log.warn("Slot '{}' foi criado concorrentemente; tratando como existente", source.slotName());
                return findSlot(conn, source).orElseThrow(() -> e);
            }
            throw e;
        }
    }

    public void dropSlot(Connection conn, String slotName) throws SQLException {
        conn.unwrap(PGConnection.class).getReplicationAPI().dropReplicationSlot(slotName);
        log.info("Slot '{}' removido", slotName);
    }

    private void verifyWalLevel(Connection conn) throws SQLException {
        try (Statement st = conn.createStatement();
             ResultSet rs = st.executeQuery("SHOW wal_level")) {
            rs.next();
            String walLevel = rs.getString(1);
            if (!"logical".equals(walLevel)) {
                throw new SourceConfigurationException("wal_level da origem é '" + walLevel + "'; replicação lógica exige 'logical'");
            }
        }
    }

    private void verifyPublication(Connection conn, String publication) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement("SELECT 1 FROM pg_publication WHERE pubname = ?")) {
            ps.setString(1, publication);
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) {
                    throw new SourceConfigurationException(
                            "publication '" + publication + "' não existe na origem");
                }
            }
        }
    }

    private Optional<SlotStatus.Existing> findSlot(Connection conn, SourceConnection source) throws SQLException {
        String sql = """
                SELECT slot_type, plugin, database, confirmed_flush_lsn::text, active
                  FROM pg_replication_slots
                 WHERE slot_name = ?
                """;
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, source.slotName());
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) {
                    return Optional.empty();
                }
                String type = rs.getString(1);
                String plugin = rs.getString(2);
                String database = rs.getString(3);
                String confirmed = rs.getString(4);
                boolean active = rs.getBoolean(5);

                if (!"logical".equals(type)) {
                    throw incompatible(source.slotName(), "é do tipo '" + type + "', esperado 'logical'");
                }
                if (!OUTPUT_PLUGIN.equals(plugin)) {
                    throw incompatible(source.slotName(), "usa o plugin '" + plugin + "', esperado '" + OUTPUT_PLUGIN + "'");
                }
                if (!source.database().equals(database)) {
                    throw incompatible(source.slotName(), "pertence ao database '" + database + "', esperado '" + source.database() + "'");
                }

                Lsn confirmedFlush = confirmed == null ? Lsn.INVALID : Lsn.parse(confirmed);
                return Optional.of(new SlotStatus.Existing(source.slotName(), confirmedFlush, active));
            }
        }
    }

    private SlotStatus.Created create(Connection conn, String slotName) throws SQLException {
        ReplicationSlotInfo info = conn.unwrap(PGConnection.class)
                .getReplicationAPI()
                .createReplicationSlot()
                .logical()
                .withSlotName(slotName)
                .withOutputPlugin(OUTPUT_PLUGIN)
                .make();

        var created = new SlotStatus.Created(
                info.getSlotName(),
                toLsn(info.getConsistentPoint()),
                info.getSnapshotName());

        log.info("Slot '{}' criado; consistent_point={}, snapshot={}",
                created.slotName(), created.consistentPoint(), created.snapshotName());
        return created;
    }

    private static SourceConfigurationException incompatible(String slotName, String reason) {
        return new SourceConfigurationException("slot '" + slotName + "' existe mas " + reason
                + ". Remova o slot ou configure outro nome.");
    }

    static Lsn toLsn(LogSequenceNumber pgLsn) {
        return Lsn.of(pgLsn.asLong());
    }
}