package muninn.admin.rest;

public record SlotDto(
        String name,
        String plugin,
        String type,
        String database,
        boolean active,
        String restartLsn,
        String confirmedFlushLsn,
        String walStatus,
        Long lagBytes,
        Long retainedWalBytes
) {
}