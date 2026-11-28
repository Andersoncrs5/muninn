package muninn.decoding;

import muninn.core.change.ChangeEvent.Truncate;
import muninn.core.lsn.Lsn;
import muninn.core.schema.RelationSchema;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import java.nio.ByteBuffer;

import static muninn.decoding.Payloads.CUSTOMERS_OID;
import static muninn.decoding.Payloads.ORDERS_OID;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class TruncateAndMetadataDecodingTest {

    private static final Lsn WAL = Lsn.parse("0/199C1B0");

    private final PgOutputDecoder decoder = new PgOutputDecoder();

    private void feed(ByteBuffer payload) {
        decoder.decode(WAL, payload);
    }

    @Nested
    class Truncates {

        @BeforeEach
        void setUp() {
            feed(Payloads.begin(0x100L, 1));
            feed(Payloads.ordersRelation());
            feed(Payloads.customersRelation());
        }

        @Test
        void truncateDeUmaTabela() {
            Truncate truncate = (Truncate) decoder.decode(WAL, Payloads.truncate(0, ORDERS_OID)).orElseThrow();

            assertThat(truncate.relations()).extracting(RelationSchema::qualifiedName)
                    .containsExactly("shop.orders");
            assertThat(truncate.cascade()).isFalse();
            assertThat(truncate.restartIdentity()).isFalse();
        }

        @Test
        void variasTabelasComCascadeERestartIdentity() {
            Truncate truncate = (Truncate) decoder.decode(WAL,
                    Payloads.truncate(3, CUSTOMERS_OID, ORDERS_OID)).orElseThrow();

            assertThat(truncate.relations()).extracting(RelationSchema::name)
                    .containsExactly("customers", "orders");
            assertThat(truncate.cascade()).isTrue();
            assertThat(truncate.restartIdentity()).isTrue();
        }

        @Test
        void relacaoDesconhecida() {
            assertThatThrownBy(() -> feed(Payloads.truncate(0, 99_999L)))
                    .isInstanceOf(DecodingException.class)
                    .hasMessageContaining("'T' (Truncate)")
                    .hasMessageContaining("relação oid 99999 sem mensagem Relation anterior");
        }

        @Test
        void opcoesDesconhecidas() {
            assertThatThrownBy(() -> feed(Payloads.truncate(4, ORDERS_OID)))
                    .hasMessageContaining("opções de Truncate desconhecidas: 4");
        }

        @Test
        void zeroRelacoes() {
            assertThatThrownBy(() -> feed(Payloads.truncate(0)))
                    .hasMessageContaining("Truncate com 0 relações");
        }

        @Test
        void contagemCorrompidaNaoAlocaLista() {
            ByteBuffer payload = PgWire.message()
                    .type('T').int32(2_000_000_000).int8(0).int32((int) ORDERS_OID)
                    .buffer();

            assertThatThrownBy(() -> feed(payload))
                    .isInstanceOf(DecodingException.class)
                    .hasMessageContaining("declara 2000000000 relações, mas só restam 4 bytes");
        }
    }

    @Test
    void truncateForaDeTransacao() {
        feed(Payloads.ordersRelation());

        assertThatThrownBy(() -> feed(Payloads.truncate(0, ORDERS_OID)))
                .hasMessageContaining("fora de transação");
    }

    @Nested
    class Origins {

        @Test
        void originDentroDaTransacaoNaoViraEvento() {
            feed(Payloads.begin(0x100L, 1));

            assertThat(decoder.decode(WAL, Payloads.origin(0xABCDL, "node_b"))).isEmpty();
            assertThat(decoder.inTransaction()).isTrue();
        }

        @Test
        void originForaDeTransacaoERejeitado() {
            assertThatThrownBy(() -> feed(Payloads.origin(0xABCDL, "node_b")))
                    .isInstanceOf(DecodingException.class)
                    .hasMessageContaining("'O' (Origin)");
        }

        @Test
        void originSemTerminadorNoNome() {
            feed(Payloads.begin(0x100L, 1));
            ByteBuffer payload = PgWire.message().type('O').int64(1L).raw((byte) 'x').buffer();

            assertThatThrownBy(() -> feed(payload)).hasMessageContaining("sem terminador");
        }
    }

    @Nested
    class Types {

        @Test
        void typeRegistraONomeLegivelSemVirarEvento() {
            assertThat(decoder.decode(Lsn.INVALID, Payloads.type(16_501, "shop", "order_status"))).isEmpty();

            assertThat(decoder.typeName(16_501)).contains("shop.order_status");
            assertThat(decoder.typeName(25)).isEmpty();
        }

        @Test
        void typeNaoExigeTransacao() {
            assertThat(decoder.inTransaction()).isFalse();

            feed(Payloads.type(16_501, "shop", "order_status"));

            assertThat(decoder.typeName(16_501)).isPresent();
        }

        @Test
        void resetLimpaOsTipos() {
            feed(Payloads.type(16_501, "shop", "order_status"));

            decoder.reset();

            assertThat(decoder.typeName(16_501)).isEmpty();
        }
    }
}