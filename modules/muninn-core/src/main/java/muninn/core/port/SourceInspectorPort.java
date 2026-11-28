package muninn.core.port;

import muninn.core.monitoring.SourceStatus;

public interface SourceInspectorPort {

    SourceStatus inspect();
}