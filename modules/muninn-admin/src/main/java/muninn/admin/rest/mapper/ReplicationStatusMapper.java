package muninn.admin.rest;

import muninn.core.lsn.Lsn;
import muninn.core.monitoring.SlotSnapshot;
import muninn.core.monitoring.SourceStatus;
import org.mapstruct.Context;
import org.mapstruct.Mapper;
import org.mapstruct.Mapping;

import java.util.OptionalLong;

@Mapper
public interface ReplicationStatusMapper {

    @Mapping(target = "configuredSlotExists", expression = "java(status.configured().isPresent())")
    ReplicationStatusDto toDto(SourceStatus status, @Context Lsn current);

    @Mapping(target = "lagBytes", expression = "java(toNullable(slot.lagBytes(current)))")
    @Mapping(target = "retainedWalBytes", expression = "java(toNullable(slot.retainedWalBytes(current)))")
    SlotDto toDto(SlotSnapshot slot, @Context Lsn current);

    default String lsnToText(Lsn lsn) {
        return lsn == null || !lsn.isValid() ? null : lsn.toString();
    }

    default Long toNullable(OptionalLong value) {
        return value.isPresent() ? value.getAsLong() : null;
    }
}