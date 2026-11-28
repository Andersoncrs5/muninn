package muninn.decoding;

import muninn.core.lsn.Lsn;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class MessageReaderTest {

    @Nested
    class Inteiros {

        @Test
        void leInteirosEmBigEndian() {
            var reader = MessageReader.of(PgWire.message()
                    .int8(0x42)
                    .int16(0x0102)
                    .int32(0x01020304)
                    .int64(0x0102030405060708L)
                    .bytes());

            assertThat(reader.readByte()).isEqualTo((byte) 0x42);
            assertThat(reader.readInt16()).isEqualTo((short) 0x0102);
            assertThat(reader.readInt32()).isEqualTo(0x01020304);
            assertThat(reader.readInt64()).isEqualTo(0x0102030405060708L);
            reader.expectEnd();
        }

        @Test
        void distingueLeiturasComESemSinal() {
            var reader = MessageReader.of(PgWire.message()
                    .int16(0xFFFF).int16(0xFFFF)
                    .int32(0xFFFFFFFF).int32(0xFFFFFFFF)
                    .bytes());

            assertThat(reader.readInt16()).isEqualTo((short) -1);
            assertThat(reader.readUnsignedInt16()).isEqualTo(65_535);
            assertThat(reader.readInt32()).isEqualTo(-1);
            assertThat(reader.readUnsignedInt32()).isEqualTo(4_294_967_295L);
        }

        @Test
        void leOTipoDaMensagemComoCaractere() {
            var reader = MessageReader.of(PgWire.message().type('B').type('t').bytes());

            assertThat(reader.readType()).isEqualTo('B');
            assertThat(reader.readType()).isEqualTo('t');
        }
    }

    @Nested
    class Strings {

        @Test
        void leStringsTerminadasEmZeroEmUtf8() {
            var reader = MessageReader.of(PgWire.message()
                    .cstring("shop")
                    .cstring("Zoë Müller")
                    .bytes());

            assertThat(reader.readString()).isEqualTo("shop");
            assertThat(reader.readString()).isEqualTo("Zoë Müller");
            reader.expectEnd();
        }

        @Test
        void aceitaStringVazia() {
            var reader = MessageReader.of(PgWire.message().cstring("").bytes());

            assertThat(reader.readString()).isEmpty();
            reader.expectEnd();
        }

        @Test
        void stringSemTerminadorEMalformada() {
            var reader = MessageReader.of("abc".getBytes(StandardCharsets.US_ASCII));

            assertThatThrownBy(reader::readString)
                    .isInstanceOf(MalformedMessageException.class)
                    .hasMessageContaining("offset 0")
                    .hasMessageContaining("sem terminador");
        }

        @Test
        void utf8InvalidoEMalformadoEmVezDeVirarCaractereDeSubstituicao() {
            var reader = MessageReader.of(PgWire.message().raw((byte) 0xC3, (byte) 0x28, (byte) 0).bytes());

            assertThatThrownBy(reader::readString)
                    .isInstanceOf(MalformedMessageException.class)
                    .hasMessageContaining("UTF-8 inválido");
        }
    }

    @Nested
    class BlocosDeBytes {

        @Test
        void leBlocoComTamanhoPrefixado() {
            var reader = MessageReader.of(PgWire.message()
                    .int32(3).raw("abc".getBytes(StandardCharsets.UTF_8))
                    .int32(2).raw((byte) 0xCA, (byte) 0xFE)
                    .bytes());

            assertThat(reader.readUtf8(reader.readInt32())).isEqualTo("abc");
            assertThat(reader.readBytes(reader.readInt32())).containsExactly(0xCA, 0xFE);
            reader.expectEnd();
        }

        @Test
        void tamanhoNegativoEMalformado() {
            var reader = MessageReader.of(new byte[8]);

            assertThatThrownBy(() -> reader.readBytes(-1))
                    .isInstanceOf(MalformedMessageException.class)
                    .hasMessageContaining("tamanho negativo");
        }
    }

    @Nested
    class LsnETimestamp {

        @Test
        void leLsnDe64Bits() {
            var reader = MessageReader.of(PgWire.message().int64(0x199C1B0L).bytes());

            assertThat(reader.readLsn()).isEqualTo(Lsn.parse("0/199C1B0"));
        }

        @Test
        void timestampContaMicrossegundosDesde2000() {
            var reader = MessageReader.of(PgWire.message()
                    .int64(0L)
                    .int64(86_400_000_000L)  // 1 dia
                    .int64(-1L)
                    .bytes());

            assertThat(reader.readTimestamp()).isEqualTo(Instant.parse("2000-01-01T00:00:00Z"));
            assertThat(reader.readTimestamp()).isEqualTo(Instant.parse("2000-01-02T00:00:00Z"));
            assertThat(reader.readTimestamp()).isEqualTo(Instant.parse("1999-12-31T23:59:59.999999Z"));
        }
    }

    @Nested
    class Erros {

        @Test
        void payloadTruncadoInformaOffsetEOQueFaltou() {
            var reader = MessageReader.of(PgWire.message().int32(7).raw((byte) 1, (byte) 2).bytes());
            reader.readInt32();

            assertThatThrownBy(reader::readInt64)
                    .isInstanceOf(MalformedMessageException.class)
                    .hasMessageContaining("offset 4")
                    .hasMessageContaining("Int64")
                    .hasMessageContaining("restam 2")
                    .extracting(e -> ((MalformedMessageException) e).offset())
                    .isEqualTo(4);
        }

        @Test
        void expectEndRejeitaBytesSobrando() {
            var reader = MessageReader.of(new byte[]{1, 2});
            reader.readByte();

            assertThatThrownBy(reader::expectEnd)
                    .isInstanceOf(MalformedMessageException.class)
                    .hasMessageContaining("sobraram 1 bytes");
        }

        @Test
        void payloadVazioFalhaNaPrimeiraLeitura() {
            var reader = MessageReader.of(new byte[0]);

            assertThatThrownBy(reader::readType).isInstanceOf(MalformedMessageException.class);
        }
    }

    @Nested
    class Isolamento {

        @Test
        void naoMexeNaPosicaoDoBufferOriginal() {
            ByteBuffer original = PgWire.message().int32(1).int32(2).buffer();

            MessageReader.of(original).readInt32();

            assertThat(original.position()).isZero();
        }

        @Test
        void offsetERelativoAoInicioDoPayload() {
            ByteBuffer original = PgWire.message().raw((byte) 9, (byte) 9, (byte) 9).int16(5).buffer();
            original.position(3);

            var reader = MessageReader.of(original);
            assertThat(reader.offset()).isZero();
            assertThat(reader.readInt16()).isEqualTo((short) 5);
            assertThat(reader.offset()).isEqualTo(2);
        }
    }

    @Test
    void leUmaMensagemBeginCompleta() {
        var reader = MessageReader.of(PgWire.message()
                .type('B')
                .int64(0x199C1B0L)
                .int64(86_400_000_000L)
                .int32(766)
                .bytes());

        assertThat(reader.readType()).isEqualTo('B');
        assertThat(reader.readLsn()).isEqualTo(Lsn.parse("0/199C1B0"));
        assertThat(reader.readTimestamp()).isEqualTo(Instant.parse("2000-01-02T00:00:00Z"));
        assertThat(reader.readUnsignedInt32()).isEqualTo(766L);
        reader.expectEnd();
    }
}