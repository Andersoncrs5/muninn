package muninn.app.config;

import io.smallrye.config.ConfigMapping;
import io.smallrye.config.WithDefault;

import java.time.Duration;

@ConfigMapping(prefix = "muninn.source")
public interface SourceConfig {

    String host();

    @WithDefault("5432")
    int port();

    String database();

    String user();

    String password();

    String slotName();

    String publication();

    @WithDefault("10s")
    Duration statusInterval();
}