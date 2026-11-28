package muninn.decoding;

import muninn.core.change.ChangeEvent;
import muninn.core.change.ChangeEvent.Begin;
import muninn.core.change.ChangeEvent.Commit;
import muninn.core.lsn.Lsn;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import java.nio.ByteBuffer;
import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class TransactionDecodingTest {

    private static final Lsn WAL = Lsn.parse("0/199C1B0");
    private static final long ONE_DAY_MICROS = 86_400_000_000L;

    private final PgOutputDecoder decoder = new PgOutputDecoder();

    private static ByteBuffer begin(long finalLsn, int xid) {
        return PgWire.message().type('B').int64(finalLsn).int64(ONE_DAY_MICROS).int32(xid).buffer();
    }

    private static ByteBuffer commit(long commitLsn, long endLsn) {
        return PgWire.message().type('C').int8(0).int64(commitLsn).int64(endLsn).int64(ONE_DAY_MICROS).buffer();
    }

    private ChangeEvent decode(ByteBuffer payload) {
        return decoder.decode(WAL, payload).orElseThrow();
    }

    @Nested
    class Parse {

        @Test
        void decodificaBegin() {
            ChangeEvent event = decode(begin(0x199C1B0L, 766));

            assertThat(event).isEqualTo(new Begin(
                    Lsn.parse("0/199C1B0"), Instant.parse("2000-01-02T00:00:00Z"), 766L));
            assertThat(begin(0x199C1B0L, 766).remaining()).isEqualTo(21);
        }

        @Test
        void xidELidoSemSinal() {
            Begin begin = (Begin) decode(begin(0x10L, 0xFFFFFFFF));

            assertThat(begin.xid()).isEqualTo(4_294_967_295L);
        }

        @Test
        void decodificaCommit() {
            decode(begin(0x199C1B0L, 766));

            ChangeEvent event = decode(commit(0x199C1B0L, 0x199C1E0L));

            assertThat(event).isEqualTo(new Commit(
                    Lsn.parse("0/199C1B0"), Lsn.parse("0/199C1E0"), Instant.parse("2000-01-02T00:00:00Z")));
            assertThat(commit(0x199C1B0L, 0x199C1E0L).remaining()).isEqualTo(26);
        }
    }

    @Nested
    class EstadoDaTransacao {

        @Test
        void beginAbreECommitFecha() {
            assertThat(decoder.inTransaction()).isFalse();

            decode(begin(0x100L, 1));
            assertThat(decoder.openTransaction()).map(Begin::xid).contains(1L);

            decode(commit(0x100L, 0x130L));
            assertThat(decoder.inTransaction()).isFalse();
        }

        @Test
        void transacoesConsecutivas() {
            decode(begin(0x100L, 1));
            decode(commit(0x100L, 0x130L));
            decode(begin(0x200L, 2));
            decode(commit(0x200L, 0x230L));

            assertThat(decoder.inTransaction()).isFalse();
        }

        @Test
        void commitSemBeginEViolacaoDeProtocolo() {
            assertThatThrownBy(() -> decode(commit(0x100L, 0x130L)))
                    .isInstanceOf(DecodingException.class)
                    .hasMessageContaining("'C' (Commit)")
                    .hasMessageContaining("sem Begin");
        }

        @Test
        void beginComTransacaoAbertaEViolacaoDeProtocolo() {
            decode(begin(0x100L, 1));

            assertThatThrownBy(() -> decode(begin(0x200L, 2)))
                    .isInstanceOf(DecodingException.class)
                    .hasMessageContaining("xid 2 com a xid 1 ainda aberta");
        }

        @Test
        void commitDeOutraTransacaoEViolacaoDeProtocolo() {
            decode(begin(0x100L, 1));

            assertThatThrownBy(() -> decode(commit(0x999L, 0x9A0L)))
                    .isInstanceOf(DecodingException.class)
                    .hasMessageContaining("commit_lsn 0/999 difere do final_lsn 0/100");
        }

        @Test
        void resetDescartaATransacaoAberta() {
            decode(begin(0x100L, 1));

            decoder.reset();

            assertThat(decoder.inTransaction()).isFalse();
            decode(begin(0x100L, 1)); // o Postgres reenvia a transação inteira
        }
    }

    @Nested
    class Malformadas {

        @Test
        void mensagemTruncadaGanhaTipoLsnOffsetETamanho() {
            ByteBuffer truncated = PgWire.message().type('B').int64(0x100L).int8(0).buffer(); // 10 bytes

            assertThatThrownBy(() -> decoder.decode(WAL, truncated))
                    .isInstanceOf(DecodingException.class)
                    .hasCauseInstanceOf(MalformedMessageException.class)
                    .hasMessageContaining("'B' (Begin)")
                    .hasMessageContaining("lsn=0/199C1B0")
                    .hasMessageContaining("offset 9")
                    .hasMessageContaining("payload de 10 bytes");
        }

        @Test
        void bytesSobrandoFalhamSemAbrirTransacao() {
            ByteBuffer withExtra = PgWire.message()
                    .type('B').int64(0x100L).int64(0L).int32(1).int8(0xFF).buffer();

            assertThatThrownBy(() -> decoder.decode(WAL, withExtra))
                    .hasMessageContaining("sobraram 1 bytes");
            assertThat(decoder.inTransaction()).isFalse();
        }

        @Test
        void beginComFinalLsnZeradoERejeitado() {
            assertThatThrownBy(() -> decode(begin(0L, 1)))
                    .hasMessageContaining("final_lsn do Begin é 0/0");
        }

        @Test
        void commitComFlagsNaoZeroERejeitado() {
            decode(begin(0x100L, 1));
            ByteBuffer flagged = PgWire.message()
                    .type('C').int8(1).int64(0x100L).int64(0x130L).int64(0L).buffer();

            assertThatThrownBy(() -> decoder.decode(WAL, flagged))
                    .hasMessageContaining("flags do Commit devem ser 0");
        }

        @Test
        void endLsnPrecisaSerPosteriorAoCommitLsn() {
            decode(begin(0x100L, 1));

            assertThatThrownBy(() -> decode(commit(0x100L, 0x100L)))
                    .hasMessageContaining("não é posterior");
        }

        @Test
        void tipoDesconhecidoERejeitado() {
            assertThatThrownBy(() -> decoder.decode(WAL, PgWire.message().type('Z').buffer()))
                    .isInstanceOf(DecodingException.class)
                    .hasMessageContaining("'Z' (desconhecido)")
                    .hasMessageContaining("tipo de mensagem desconhecido");
        }

        @Test
        void payloadVazioERejeitado() {
            assertThatThrownBy(() -> decoder.decode(WAL, ByteBuffer.allocate(0)))
                    .isInstanceOf(DecodingException.class)
                    .hasMessageContaining("'?'")
                    .hasMessageContaining("payload de 0 bytes");
        }

        /** Temporário: some quando F1.4–F1.6 implementarem estes tipos. */
        @Test
        void mensagensAindaNaoImplementadasSaoRejeitadas() {
            assertThatThrownBy(() -> decoder.decode(WAL, PgWire.message().type('R').buffer()))
                    .hasMessageContaining("ainda não suportada");
        }
    }

    @Test
    void naoAlteraOBufferRecebido() {
        ByteBuffer payload = begin(0x100L, 1);

        decoder.decode(WAL, payload);

        assertThat(payload.position()).isZero();
        assertThat(payload.remaining()).isEqualTo(21);
    }
}