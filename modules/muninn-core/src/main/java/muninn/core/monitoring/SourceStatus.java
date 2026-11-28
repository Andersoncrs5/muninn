package muninn.core.monitoring;

import muninn.core.lsn.Lsn;

import java.util.List;
import java.util.Objects;
import java.util.Optional;

public record SourceStatus(Lsn currentWalLsn, String configuredSlot, List<SlotSnapshot> slots) {

    public SourceStatus {
        Objects.requireNonNull(currentWalLsn);
        Objects.requireNonNull(configuredSlot);
        slots = List.copyOf(slots);
    }

    public Optional<SlotSnapshot> configured() {
        return slots.stream().filter(s -> s.name().equals(configuredSlot)).findFirst();
    }
}