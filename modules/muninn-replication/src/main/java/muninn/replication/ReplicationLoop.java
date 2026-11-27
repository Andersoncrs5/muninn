package muninn.replication;

import lombok.extern.slf4j.Slf4j;
import muninn.core.lsn.Lsn;
import muninn.core.pipeline.SourceConnection;
import org.postgresql.PGConnection;
import org.postgresql.replication.LogSequenceNumber;
import org.postgresql.replication.PGReplicationStream;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.ByteBuffer;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.Duration;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

public final class ReplicationLoop {

    private static final Logger log = LoggerFactory.getLogger(ReplicationLoop.class);

    public enum State { NEW, STARTING, STREAMING, STOPPED, FAILED }

    private static final String PROTO_VERSION = "1";

    private final ReplicationConnectionFactory connections;
    private final SlotManager slots;
    private final RawMessageHandler handler;
    private final IdleBackoff idle;
    private final CountDownLatch startedOrFailed = new CountDownLatch(1);

    private volatile State state = State.NEW;
    private volatile Throwable failure;
    private volatile boolean running;
    private Thread thread;

    public ReplicationLoop(ReplicationConnectionFactory connections, SlotManager slots, RawMessageHandler handler) {
        this.connections = Objects.requireNonNull(connections);
        this.slots = Objects.requireNonNull(slots);
        this.handler = Objects.requireNonNull(handler);
        this.idle = IdleBackoff.defaults();
    }

    public synchronized void start() {
        if (state != State.NEW) {
            throw new IllegalStateException("loop já iniciado (estado " + state + ")");
        }

        running = true;
        state = State.STARTING;
        thread = Thread.ofPlatform()
                .name("muninn-replication-" + source().slotName())
                .daemon(true)
                .unstarted(this::run);
        thread.start();
    }

    public boolean stop(Duration timeout) throws InterruptedException {
        running = false;
        if (thread == null) {
            return true;
        }

        thread.join(timeout);
        if (thread.isAlive()) {
            thread.interrupt();
            return false;
        }
        return true;
    }

    public boolean awaitStreaming(Duration timeout) throws InterruptedException {
        return startedOrFailed.await(timeout.toMillis(), TimeUnit.MILLISECONDS) && state == State.STREAMING;
    }

    public State state() {
        return state;
    }

    public Optional<Throwable> failure() {
        return Optional.ofNullable(failure);
    }

    private SourceConnection source() {
        return connections.source();
    }

    private void run() {
        try (Connection conn = connections.open()) {
            Lsn startLsn = resolveStartLsn(conn);

            try (PGReplicationStream stream = openStream(conn, startLsn)) {
                state = State.STREAMING;
                startedOrFailed.countDown();
                log.info("Streaming iniciado no slot '{}' a partir de {}", source().slotName(), startLsn);

                while (running) {
                    ByteBuffer message = stream.readPending();
                    if (message == null) {
                        idle.pause();
                        continue;
                    }
                    idle.reset();
                    handler.onMessage(SlotManager.toLsn(stream.getLastReceiveLSN()), message);
                }
            }
            state = State.STOPPED;
            log.info("Loop de replicação parado");

        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            state = State.STOPPED;
            log.info("Loop de replicação interrompido");
        } catch (Exception e) {
            failure = e;
            state = State.FAILED;
            log.error("Loop de replicação falhou", e);
        } finally {
            startedOrFailed.countDown();
        }
    }

    private Lsn resolveStartLsn(Connection conn) throws SQLException {
        return switch (slots.ensureSlot(conn, source())) {
            case SlotStatus.Created created -> created.consistentPoint();
            case SlotStatus.Existing existing -> {
                if (existing.active()) {
                    throw new IllegalStateException(
                            "slot '" + existing.slotName() + "' está em uso por outra conexão");
                }
                yield existing.confirmedFlushLsn();
            }
        };
    }

    private PGReplicationStream openStream(Connection conn, Lsn startLsn) throws SQLException {
        return conn.unwrap(PGConnection.class)
                .getReplicationAPI()
                .replicationStream()
                .logical()
                .withSlotName(source().slotName())
                .withStartPosition(LogSequenceNumber.valueOf(startLsn.asLong()))
                .withSlotOption("proto_version", PROTO_VERSION)
                .withSlotOption("publication_names", source().publication())
                .withStatusInterval((int) source().statusInterval().toMillis(), TimeUnit.MILLISECONDS)
                .start();
    }
}