package muninn.admin.rest;

import jakarta.ws.rs.GET;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.MediaType;
import muninn.core.monitoring.SourceStatus;
import muninn.core.port.SourceInspectorPort;

@Path("/admin/replication")
@Produces(MediaType.APPLICATION_JSON)
public class ReplicationAdminResource {

    private final SourceInspectorPort inspector;
    private final ReplicationStatusMapper mapper;

    ReplicationAdminResource(SourceInspectorPort inspector, ReplicationStatusMapper mapper) {
        this.inspector = inspector;
        this.mapper = mapper;
    }

    @GET
    public ReplicationStatusDto status() {
        SourceStatus status = inspector.inspect();
        return mapper.toDto(status, status.currentWalLsn());
    }
}