package muninn.replication;

import muninn.core.lsn.Lsn;
import muninn.core.monitoring.SlotSnapshot;
import muninn.core.monitoring.SourceStatus;
import muninn.core.port.SourceInspectorPort;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

public final class PgSourceInspector implements SourceInspectorPort {

    private static final String SLOTS_SQL = """
            SELECT slot_name, plugin, slot_type, database, active,
                   restart_lsn::text, confirmed_flush_lsn::text, wal_status
              FROM pg_replication_slots
             ORDER BY slot_name
            """;

    private final DataSource dataSource;
    private final String configuredSlot;

    public PgSourceInspector(DataSource dataSource, String configuredSlot) {
        this.dataSource = Objects.requireNonNull(dataSource);
        this.configuredSlot = Objects.requireNonNull(configuredSlot);
    }

    @Override
    public SourceStatus inspect() {
        try (Connection conn = dataSource.getConnection();
             Statement st = conn.createStatement()) {

            List<SlotSnapshot> slots = new ArrayList<>();
            try (ResultSet rs = st.executeQuery(SLOTS_SQL)) {
                while (rs.next()) {
                    slots.add(new SlotSnapshot(
                            rs.getString(1),
                            rs.getString(2),
                            rs.getString(3),
                            rs.getString(4),
                            rs.getBoolean(5),
                            parseNullable(rs.getString(6)),
                            parseNullable(rs.getString(7)),
                            rs.getString(8)));
                }
            }

            Lsn current;
            try (ResultSet rs = st.executeQuery("SELECT pg_current_wal_lsn()::text")) {
                rs.next();
                current = Lsn.parse(rs.getString(1));
            }

            return new SourceStatus(current, configuredSlot, slots);

        } catch (SQLException e) {
            throw new IllegalStateException("falha ao consultar o estado de replicação da origem", e);
        }
    }

    private static Lsn parseNullable(String text) {
        return text == null ? Lsn.INVALID : Lsn.parse(text);
    }
}