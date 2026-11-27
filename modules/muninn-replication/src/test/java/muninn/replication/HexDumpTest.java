package muninn.replication;

import org.junit.jupiter.api.Test;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;

import static org.assertj.core.api.Assertions.assertThat;

class HexDumpTest {

    @Test
    void formataLinhaCompleta() {
        byte[] bytes = "ABCDEFGHIJKLMNOP".getBytes(StandardCharsets.US_ASCII);

        assertThat(HexDump.format(bytes, 256)).isEqualTo(
                "00000000  41 42 43 44 45 46 47 48  49 4a 4b 4c 4d 4e 4f 50  |ABCDEFGHIJKLMNOP|");
    }

    @Test
    void formataLinhaParcialENaoImprimiveis() {
        byte[] bytes = {'B', 0x00, 0x01, (byte) 0xff};

        assertThat(HexDump.format(bytes, 256)).isEqualTo(
                "00000000  42 00 01 ff                                       |B...|");
    }

    @Test
    void quebraEmVariasLinhas() {
        byte[] bytes = new byte[20];

        assertThat(HexDump.format(bytes, 256).lines())
                .hasSize(2)
                .last().asString().startsWith("00000010  00 00 00 00");
    }

    @Test
    void truncaNoLimite() {
        byte[] bytes = new byte[100];

        String dump = HexDump.format(bytes, 32);

        assertThat(dump.lines()).hasSize(3);
        assertThat(dump).endsWith("... (68 bytes omitidos)");
    }

    @Test
    void naoConsomeOBuffer() {
        ByteBuffer buffer = ByteBuffer.wrap(new byte[]{'I', 1, 2, 3});

        HexDump.format(buffer, 256);

        assertThat(buffer.position()).isZero();
        assertThat(buffer.remaining()).isEqualTo(4);
    }

    @Test
    void bufferVazio() {
        assertThat(HexDump.format(new byte[0], 256)).isEmpty();
    }
}