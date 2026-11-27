package muninn.replication;

import muninn.core.lsn.Lsn;
import muninn.testkit.containers.LogicalPostgres;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

@Testcontainers
class ReplicationLoopIT {

    private static final String PUBLICATION = "loop_pub";

    @Container
    static final PostgreSQLContainer PG = LogicalPostgres.create();

    private ReplicationLoop loop;

    @BeforeAll
    static void schema() {
        LogicalPostgres.exec(PG,
                "CREATE TABLE public.items (id bigint PRIMARY KEY, name text)",
                "CREATE PUBLICATION " + PUBLICATION + " FOR TABLE public.items");
    }

    @AfterEach
    void cleanup() throws Exception {
        if (loop != null) {
            loop.stop(Duration.ofSeconds(5));
        }
        LogicalPostgres.exec(PG,
                "SELECT pg_drop_replication_slot(slot_name) FROM pg_replication_slots WHERE NOT active");
    }

    @Test
    void insertNaOrigemChegaComoBeginRelationInsertCommit() throws Exception {
        List<Character> types = new CopyOnWriteArrayList<>();
        loop = startLoop("slot_insert", (lsn, payload) -> types.add((char) payload.get(payload.position())));

        LogicalPostgres.exec(PG, "INSERT INTO public.items (id, name) VALUES (1, 'primeiro')");

        await().atMost(Duration.ofSeconds(10))
                .untilAsserted(() -> assertThat(types).containsExactly('B', 'R', 'I', 'C'));
    }

    @Test
    void transacaoComRollbackNaoGeraMensagens() throws Exception {
        List<Character> types = new CopyOnWriteArrayList<>();
        loop = startLoop("slot_rollback", (lsn, payload) -> types.add((char) payload.get(payload.position())));

        LogicalPostgres.exec(PG,
                "BEGIN",
                "INSERT INTO public.items (id, name) VALUES (100, 'descartado')",
                "ROLLBACK",
                "INSERT INTO public.items (id, name) VALUES (101, 'mantido')");

        await().atMost(Duration.ofSeconds(10))
                .untilAsserted(() -> assertThat(types).containsExactly('B', 'R', 'I', 'C'));
    }

    @Test
    void lsnDoCabecalhoSegueOWalExcetoEmMensagensDeMetadado() throws Exception {
        record Captured(char type, Lsn lsn) { }
        List<Captured> messages = new CopyOnWriteArrayList<>();
        loop = startLoop("slot_lsn", (lsn, payload) ->
                messages.add(new Captured((char) payload.get(payload.position()), lsn)));

        LogicalPostgres.exec(PG, "INSERT INTO public.items (id, name) VALUES (200, 'a')");
        LogicalPostgres.exec(PG, "INSERT INTO public.items (id, name) VALUES (201, 'b')");

        await().atMost(Duration.ofSeconds(10)).until(() -> messages.size() >= 7);

        // Relation é metadado gerado pelo pgoutput, não um registro do WAL: chega com 0/0
        assertThat(messages).filteredOn(m -> m.type() == 'R')
                .isNotEmpty()
                .allMatch(m -> m.lsn().equals(Lsn.INVALID));

        // As demais mensagens têm LSN válido e nunca andam para trás (mas podem repetir)
        List<Lsn> walLsns = messages.stream()
                .filter(m -> m.type() != 'R')
                .map(Captured::lsn)
                .toList();

        assertThat(walLsns).allMatch(Lsn::isValid);
        assertThat(walLsns).isSortedAccordingTo(Lsn::compareTo);
        assertThat(walLsns.getLast()).isGreaterThan(walLsns.getFirst());
    }

    @Test
    void paraRapidamenteQuandoOcioso() throws Exception {
        loop = startLoop("slot_stop", (lsn, payload) -> { });

        long start = System.nanoTime();
        boolean stopped = loop.stop(Duration.ofSeconds(2));

        assertThat(stopped).isTrue();
        assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofMillis(500));
        assertThat(loop.state()).isEqualTo(ReplicationLoop.State.STOPPED);
    }

    @Test
    void falhaNoHandlerDerrubaOLoopComACausa() throws Exception {
        loop = startLoop("slot_falha", (lsn, payload) -> {
            throw new IllegalStateException("handler quebrou");
        });

        LogicalPostgres.exec(PG, "INSERT INTO public.items (id, name) VALUES (300, 'x')");

        await().atMost(Duration.ofSeconds(10))
                .until(() -> loop.state() == ReplicationLoop.State.FAILED);
        assertThat(loop.failure()).get().extracting(Throwable::getMessage).isEqualTo("handler quebrou");
    }

    private ReplicationLoop startLoop(String slotName, RawMessageHandler handler) throws InterruptedException {
        var source = LogicalPostgres.sourceConnection(PG, slotName, PUBLICATION);
        var replicationLoop = new ReplicationLoop(new ReplicationConnectionFactory(source), new SlotManager(), handler);
        replicationLoop.start();
        assertThat(replicationLoop.awaitStreaming(Duration.ofSeconds(10))).isTrue();
        return replicationLoop;
    }
}