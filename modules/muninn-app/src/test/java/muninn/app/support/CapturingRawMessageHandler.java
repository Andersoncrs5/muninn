package muninn.app.support;

import jakarta.annotation.Priority;
import jakarta.enterprise.inject.Alternative;
import jakarta.inject.Singleton;
import muninn.core.lsn.Lsn;
import muninn.replication.HexDumpLogger;
import muninn.replication.RawMessageHandler;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

@Alternative
@Priority(1)
@Singleton
public class CapturingRawMessageHandler implements RawMessageHandler {

    public record Captured(char type, Lsn walLsn, byte[] payload, String threadName) {

        public boolean payloadContains(String text) {
            return new String(payload, StandardCharsets.UTF_8).contains(text);
        }
    }

    private final HexDumpLogger delegate = new HexDumpLogger();
    private final List<Captured> messages = new CopyOnWriteArrayList<>();

    @Override
    public void onMessage(Lsn walLsn, ByteBuffer payload) {
        byte[] bytes = new byte[payload.remaining()];
        payload.duplicate().get(bytes);

        messages.add(new Captured((char) bytes[0], walLsn, bytes, Thread.currentThread().getName()));
        delegate.onMessage(walLsn, payload);
    }

    public List<Captured> messages() {
        return List.copyOf(messages);
    }

    public void clear() {
        messages.clear();
    }
}