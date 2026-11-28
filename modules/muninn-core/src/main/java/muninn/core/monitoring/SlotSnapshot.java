package muninn.core.monitoring;

import muninn.core.lsn.Lsn;

import java.util.OptionalLong;

public record SlotSnapshot(
        String name,
        String plugin,
        String type,
        String database,
        boolean active,
        Lsn restartLsn,
        Lsn confirmedFlushLsn,
        String walStatus
) {

    public OptionalLong lagBytes(Lsn currentWalLsn) {
        return confirmedFlushLsn.isValid()
                ? OptionalLong.of(currentWalLsn.bytesSince(confirmedFlushLsn))
                : OptionalLong.empty();
    }

    /** Quanto WAL este slot impede a origem de reciclar: é o que enche o disco. */
    public OptionalLong retainedWalBytes(Lsn currentWalLsn) {
        return restartLsn.isValid()
                ? OptionalLong.of(currentWalLsn.bytesSince(restartLsn))
                : OptionalLong.empty();
    }
}