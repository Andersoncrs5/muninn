package muninn.app.pipeline;

import io.quarkus.runtime.ShutdownEvent;
import io.quarkus.runtime.StartupEvent;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Observes;
import lombok.extern.slf4j.Slf4j;
import muninn.replication.ReplicationLoop;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Duration;

@ApplicationScoped
public class ReplicationBootstrap {

    private static final Duration START_TIMEOUT = Duration.ofSeconds(30);
    private static final Duration STOP_TIMEOUT = Duration.ofSeconds(10);
    private static final Logger log = LoggerFactory.getLogger(ReplicationBootstrap.class);

    private final ReplicationLoop loop;
    private final boolean enabled;

    ReplicationBootstrap(
            ReplicationLoop loop,
            @ConfigProperty(name = "muninn.replication.enabled", defaultValue = "true") boolean enabled
    ) {
        this.loop = loop;
        this.enabled = enabled;
    }

    void onStart(@Observes StartupEvent event) throws InterruptedException {
        if (!enabled) {
            log.warn("Replicação desabilitada (muninn.replication.enabled=false)");
            return;
        }
        loop.start();
        if (!loop.awaitStreaming(START_TIMEOUT)) {
            throw new IllegalStateException(
                    "o streaming de replicação não iniciou (estado " + loop.state() + ")",
                    loop.failure().orElse(null));
        }
    }

    void onStop(@Observes ShutdownEvent event) {
        try {
            if (!loop.stop(STOP_TIMEOUT)) {
                log.warn("Loop de replicação não parou em {}; thread interrompida", STOP_TIMEOUT);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}