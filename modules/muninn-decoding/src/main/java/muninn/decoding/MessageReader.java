package muninn.decoding;

import muninn.core.lsn.Lsn;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Objects;

/**
 * Sequential reader of the payload of a pgoutput message.

 * <ul>
 * <li>Everything in big-endian (network order), as in the protocol.</li>
 * <li>Every read checks beforehand if there are enough bytes; an invalid payload becomes
 * {@link MalformedMessageException} with the offset, never {@code BufferUnderflowException}.</li>

 * <li>Works on a {@code duplicate()}: the position of the original buffer does not change.</li>

 * </ul>
 * Not thread-safe. One instance per message.
 */
public final class MessageReader {

    static final Instant PG_EPOCH = Instant.parse("2000-01-01T00:00:00Z");

    private final ByteBuffer buf;
    private final int start;

    private MessageReader(ByteBuffer buf) {
        this.buf = buf;
        this.start = buf.position();
    }

    public static MessageReader of(ByteBuffer payload) {
        Objects.requireNonNull(payload, "payload");
        return new MessageReader(payload.duplicate().order(ByteOrder.BIG_ENDIAN));
    }

    public static MessageReader of(byte[] payload) {
        Objects.requireNonNull(payload, "payload");
        return of(ByteBuffer.wrap(payload));
    }

    public byte readByte() {
        require(1, "Byte1");
        return buf.get();
    }

    /** Message type byte ('B', 'C', 'R', 'I', ...) or marker byte ('n', 'u', 't', 'K', 'O', 'N'). */
    public char readType() {
        return (char) (readByte() & 0xFF);
    }

    public short readInt16() {
        require(Short.BYTES, "Int16");
        return buf.getShort();
    }

    public int readUnsignedInt16() {
        return Short.toUnsignedInt(readInt16());
    }

    public int readInt32() {
        require(Integer.BYTES, "Int32");
        return buf.getInt();
    }

    /** Para xid e OIDs, que são unsigned de 32 bits no Postgres. */
    public long readUnsignedInt32() {
        return Integer.toUnsignedLong(readInt32());
    }

    public long readInt64() {
        require(Long.BYTES, "Int64");
        return buf.getLong();
    }

    // ------------------------------------------------------- tipos do protocolo

    public Lsn readLsn() {
        return Lsn.of(readInt64());
    }

    /** Timestamp do protocolo: microssegundos desde 2000-01-01 UTC. */
    public Instant readTimestamp() {
        long micros = readInt64();
        return PG_EPOCH.plus(micros, ChronoUnit.MICROS);
    }

    /** String terminada em {@code \0}, em UTF-8 (client_encoding da sessão). */
    public String readString() {
        int from = buf.position();
        int terminator = -1;
        for (int i = from; i < buf.limit(); i++) {
            if (buf.get(i) == 0) {
                terminator = i;
                break;
            }
        }
        if (terminator < 0) {
            throw malformed("String sem terminador \\0 (restam " + buf.remaining() + " bytes)");
        }
        String value = decodeUtf8(terminator - from);
        buf.get();
        return value;
    }

    public byte[] readBytes(int length) {
        requireLength(length);
        require(length, "Byte" + length);
        byte[] out = new byte[length];
        buf.get(out);
        return out;
    }

    /** Bloco de bytes com tamanho conhecido, decodificado como UTF-8. */
    public String readUtf8(int length) {
        requireLength(length);
        require(length, "texto UTF-8 de " + length + " bytes");
        return decodeUtf8(length);
    }

    // ------------------------------------------------------------------ estado

    /** Posição atual relativa ao início do payload. */
    public int offset() {
        return buf.position() - start;
    }

    public int remaining() {
        return buf.remaining();
    }

    public boolean hasRemaining() {
        return buf.hasRemaining();
    }

    /** Toda mensagem deve ser consumida por inteiro; bytes sobrando indicam leitura errada. */
    public void expectEnd() {
        if (buf.hasRemaining()) {
            throw malformed("sobraram " + buf.remaining() + " bytes após o fim da mensagem");
        }
    }

    // ---------------------------------------------------------------- internos

    private void require(int bytes, String what) {
        if (buf.remaining() < bytes) {
            throw malformed("esperado " + what + " (" + bytes + " bytes), restam " + buf.remaining());
        }
    }

    private void requireLength(int length) {
        if (length < 0) {
            throw malformed("tamanho negativo: " + length);
        }
    }

    private String decodeUtf8(int length) {
        ByteBuffer slice = buf.slice(buf.position(), length);
        try {
            String value = StandardCharsets.UTF_8.newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(slice)
                    .toString();
            buf.position(buf.position() + length);
            return value;
        } catch (CharacterCodingException e) {
            throw new MalformedMessageException(offset(), "UTF-8 inválido em " + length + " bytes", e);
        }
    }

    private MalformedMessageException malformed(String detail) {
        return new MalformedMessageException(offset(), detail);
    }
}