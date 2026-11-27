package muninn.replication;

import muninn.core.lsn.Lsn;

import java.util.Objects;

public sealed interface SlotStatus {

    String slotName();

    record Created(String slotName, Lsn consistentPoint, String snapshotName) implements SlotStatus {
        public Created {
            Objects.requireNonNull(slotName);
            Objects.requireNonNull(consistentPoint);
        }
    }

    record Existing(String slotName, Lsn confirmedFlushLsn, boolean active) implements SlotStatus {
        public Existing {
            Objects.requireNonNull(slotName);
            Objects.requireNonNull(confirmedFlushLsn);
        }
    }
}