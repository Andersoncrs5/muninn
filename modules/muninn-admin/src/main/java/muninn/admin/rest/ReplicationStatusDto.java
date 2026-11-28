package muninn.admin.rest;

import java.util.List;

public record ReplicationStatusDto(
        String currentWalLsn,
        String configuredSlot,
        boolean configuredSlotExists,
        List<SlotDto> slots
) {
}