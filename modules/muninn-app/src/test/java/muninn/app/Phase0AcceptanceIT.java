package muninn.app;

import io.agroal.api.AgroalDataSource;
import io.quarkus.agroal.DataSource;
import io.quarkus.test.common.WithTestResource;
import io.quarkus.test.junit.QuarkusTest;
import jakarta.inject.Inject;
import muninn.app.support.CapturingRawMessageHandler;
import muninn.app.support.CapturingRawMessageHandler.Captured;
import muninn.testkit.containers.LogicalPostgresResource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.sql.Connection;
import java.sql.Statement;
import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

@QuarkusTest
@WithTestResource(LogicalPostgresResource.class)
class Phase0AcceptanceIT {

    @Inject
    CapturingRawMessageHandler handler;

    @Inject
    @DataSource("source")
    AgroalDataSource source;

    @BeforeEach
    void clear() {
        handler.clear();
    }

    @Test
    void insertNaOrigemFazBytesChegaremAoStream() throws Exception {
        execOnSource("INSERT INTO public.items (id, name) VALUES (42, 'fase0-aceite')");

        await().atMost(Duration.ofSeconds(10)).untilAsserted(() -> {
            assertThat(handler.messages())
                    .extracting(Captured::type)
                    .containsSubsequence('B', 'I', 'C');

            assertThat(handler.messages())
                    .filteredOn(m -> m.type() == 'I')
                    .anyMatch(m -> m.payloadContains("fase0-aceite"));
        });
    }

    @Test
    void mensagensSaoRecebidasNaThreadDedicadaDeReplicacao() throws Exception {
        execOnSource("INSERT INTO public.items (id, name) VALUES (43, 'thread-check')");

        await().atMost(Duration.ofSeconds(10))
                .until(() -> handler.messages().stream().anyMatch(m -> m.payloadContains("thread-check")));

        assertThat(handler.messages())
                .extracting(Captured::threadName)
                .allMatch(name -> name.equals("muninn-replication-" + LogicalPostgresResource.SLOT));
    }

    private void execOnSource(String sql) throws Exception {
        try (Connection conn = source.getConnection();
             Statement st = conn.createStatement()) {
            st.executeUpdate(sql);
        }
    }
}