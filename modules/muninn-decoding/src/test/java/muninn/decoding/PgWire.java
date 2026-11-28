package muninn.decoding;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;

final class PgWire {

    private final ByteArrayOutputStream out = new ByteArrayOutputStream();
    private final DataOutputStream data = new DataOutputStream(out);

    private PgWire() {
    }

    static PgWire message() {
        return new PgWire();
    }

    PgWire type(char type) {
        return int8(type);
    }

    PgWire int8(int value) {
        return write(() -> data.writeByte(value));
    }

    PgWire int16(int value) {
        return write(() -> data.writeShort(value));
    }

    PgWire int32(int value) {
        return write(() -> data.writeInt(value));
    }

    PgWire int64(long value) {
        return write(() -> data.writeLong(value));
    }

    PgWire cstring(String value) {
        raw(value.getBytes(StandardCharsets.UTF_8));
        return int8(0);
    }

    PgWire raw(byte... bytes) {
        return write(() -> data.write(bytes));
    }

    byte[] bytes() {
        return out.toByteArray();
    }

    ByteBuffer buffer() {
        return ByteBuffer.wrap(bytes());
    }

    private PgWire write(IoAction action) {
        try {
            action.run();
            return this;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    @FunctionalInterface
    private interface IoAction {
        void run() throws IOException;
    }
}