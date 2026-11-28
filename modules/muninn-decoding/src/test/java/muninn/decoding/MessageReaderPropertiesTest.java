package muninn.decoding;

import net.jqwik.api.Assume;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.constraints.IntRange;
import net.jqwik.api.constraints.Size;
import net.jqwik.api.constraints.StringLength;

import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class MessageReaderPropertiesTest {

    @Property
    void int64FazIdaEVolta(@ForAll long value) {
        var reader = MessageReader.of(PgWire.message().int64(value).bytes());

        assertThat(reader.readInt64()).isEqualTo(value);
        reader.expectEnd();
    }

    @Property
    void int32SemSinalNuncaENegativo(@ForAll int value) {
        var reader = MessageReader.of(PgWire.message().int32(value).bytes());

        assertThat(reader.readUnsignedInt32())
                .isNotNegative()
                .isEqualTo(Integer.toUnsignedLong(value));
    }

    @Property
    void stringFazIdaEVolta(@ForAll @StringLength(max = 64) String value) {
        Assume.that(value.indexOf('\0') < 0);
        Assume.that(value.equals(new String(value.getBytes(StandardCharsets.UTF_8), StandardCharsets.UTF_8)));

        var reader = MessageReader.of(PgWire.message().cstring(value).bytes());

        assertThat(reader.readString()).isEqualTo(value);
        reader.expectEnd();
    }

    @Property(tries = 2_000)
    void bytesArbitrariosSoFalhamComMalformedMessage(
            @ForAll @Size(max = 64) byte[] payload,
            @ForAll @Size(max = 20) List<@IntRange(min = 0, max = 7) Integer> operations) {

        var reader = MessageReader.of(payload);
        try {
            for (int op : operations) {
                switch (op) {
                    case 0 -> reader.readByte();
                    case 1 -> reader.readInt16();
                    case 2 -> reader.readUnsignedInt32();
                    case 3 -> reader.readInt64();
                    case 4 -> reader.readString();
                    case 5 -> reader.readBytes(reader.readInt32());
                    case 6 -> reader.readUtf8(reader.readInt32());
                    case 7 -> reader.readTimestamp();
                    default -> throw new IllegalStateException("operação desconhecida: " + op);
                }
            }
        } catch (MalformedMessageException expected) {
            assertThat(expected.offset()).isBetween(0, payload.length);
        }
    }
}