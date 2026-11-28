package muninn.decoding;

import muninn.core.lsn.Lsn;
import muninn.core.schema.ColumnDef;
import muninn.core.schema.RelationSchema;
import muninn.core.schema.ReplicaIdentity;
import muninn.decoding.Payloads.Col;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import java.nio.ByteBuffer;
import java.util.List;

import static muninn.decoding.Payloads.INT8;
import static muninn.decoding.Payloads.NUMERIC;
import static muninn.decoding.Payloads.ORDERS_OID;
import static muninn.decoding.Payloads.TEXT;
import static muninn.decoding.Payloads.TIMESTAMPTZ;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class RelationDecodingTest {

    /** Relation vem com LSN de cabeçalho 0/0 (finding da Fase 0). */
    private static final Lsn HEADER = Lsn.INVALID;

    private final PgOutputDecoder decoder = new PgOutputDecoder();

    private void feed(ByteBuffer payload) {
        decoder.decode(HEADER, payload);
    }

    @Nested
    class Parse {

        @Test
        void relationNaoViraEventoMasAlimentaOCache() {
            assertThat(decoder.decode(HEADER, Payloads.ordersRelation())).isEmpty();

            assertThat(decoder.relation(ORDERS_OID)).contains(new RelationSchema(
                    ORDERS_OID, "shop", "orders", ReplicaIdentity.DEFAULT, List.of(
                    new ColumnDef("id", INT8, -1, true),
                    new ColumnDef("customer_id", INT8, -1, false),
                    new ColumnDef("status", TEXT, -1, false),
                    new ColumnDef("updated_at", TIMESTAMPTZ, -1, false))));
            assertThat(decoder.knownRelations()).isEqualTo(1);
        }

        @Test
        void preservaModificadorDeTipoEReplicaIdentity() {
            int numeric12x2 = ((12 << 16) | 2) + 4; // typmod de numeric(12,2)
            feed(Payloads.relation(16_500L, "shop", "order_items", 'f',
                    Col.key("id", INT8),
                    new Col("unit_price", NUMERIC, numeric12x2, false)));

            RelationSchema items = decoder.relation(16_500L).orElseThrow();
            assertThat(items.replicaIdentity()).isEqualTo(ReplicaIdentity.FULL);
            assertThat(items.column("unit_price").typeModifier()).isEqualTo(numeric12x2);
        }

        @Test
        void oidAcimaDe2a31NaoViraNegativo() {
            feed(Payloads.relation(3_000_000_000L, "shop", "big", 'd', Col.key("id", INT8)));

            assertThat(decoder.relation(3_000_000_000L)).isPresent();
        }

        @Test
        void aceitaTabelaSemColunasENamespaceVazio() {
            feed(Payloads.relation(1L, "", "vazia", 'n'));

            assertThat(decoder.relation(1L).orElseThrow().columns()).isEmpty();
        }
    }

    @Nested
    class Cache {

        @Test
        void relationReenviadaSobrescreveOEsquema() {
            feed(Payloads.ordersRelation());
            feed(Payloads.relation(ORDERS_OID, "shop", "orders", 'd',
                    Col.key("id", INT8), Col.of("status", TEXT), Col.of("notes", TEXT)));

            assertThat(decoder.relation(ORDERS_OID).orElseThrow().columns())
                    .extracting(ColumnDef::name)
                    .containsExactly("id", "status", "notes");
            assertThat(decoder.knownRelations()).isEqualTo(1);
        }

        @Test
        void reenvioIdenticoEInofensivo() {
            feed(Payloads.ordersRelation());
            RelationSchema first = decoder.relation(ORDERS_OID).orElseThrow();

            feed(Payloads.ordersRelation());

            assertThat(decoder.relation(ORDERS_OID)).contains(first);
        }

        @Test
        void relationDentroDaTransacaoNaoAlteraOEstadoDela() {
            feed(Payloads.begin(0x100L, 1));
            feed(Payloads.ordersRelation());

            assertThat(decoder.inTransaction()).isTrue();
            feed(Payloads.commit(0x100L, 0x130L));
            assertThat(decoder.inTransaction()).isFalse();
        }

        @Test
        void resetLimpaOCache() {
            feed(Payloads.ordersRelation());

            decoder.reset();

            assertThat(decoder.relation(ORDERS_OID)).isEmpty();
            assertThat(decoder.knownRelations()).isZero();
        }
    }

    @Nested
    class Malformadas {

        @Test
        void replicaIdentityDesconhecida() {
            assertThatThrownBy(() -> feed(Payloads.relation(1L, "shop", "x", 'z')))
                    .isInstanceOf(DecodingException.class)
                    .hasMessageContaining("'R' (Relation)")
                    .hasMessageContaining("replica identity desconhecida: 'z'");
        }

        @Test
        void flagsDeColunaDesconhecidas() {
            ByteBuffer payload = PgWire.message()
                    .type('R').int32(1).cstring("shop").cstring("x").type('d').int16(1)
                    .int8(2).cstring("id").int32(INT8).int32(-1)
                    .buffer();

            assertThatThrownBy(() -> feed(payload))
                    .hasMessageContaining("flags de coluna desconhecidas: 2");
        }

        @Test
        void numeroDeColunasNegativo() {
            ByteBuffer payload = PgWire.message()
                    .type('R').int32(1).cstring("shop").cstring("x").type('d').int16(-1)
                    .buffer();

            assertThatThrownBy(() -> feed(payload))
                    .hasMessageContaining("número de colunas negativo");
        }

        @Test
        void colunaDuplicadaViraErroDeProtocoloNaoIllegalArgument() {
            assertThatThrownBy(() -> feed(Payloads.relation(1L, "shop", "x", 'd',
                    Col.key("id", INT8), Col.of("id", TEXT))))
                    .isInstanceOf(DecodingException.class)
                    .hasCauseInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("Coluna duplicada");
        }

        @Test
        void colunasAMenosQueODeclaradoETruncamento() {
            ByteBuffer payload = PgWire.message()
                    .type('R').int32(1).cstring("shop").cstring("x").type('d').int16(2)
                    .int8(1).cstring("id").int32(INT8).int32(-1)
                    .buffer();

            assertThatThrownBy(() -> feed(payload))
                    .isInstanceOf(DecodingException.class)
                    .hasCauseInstanceOf(MalformedMessageException.class)
                    .hasMessageContaining("lsn=0/0");
        }

        @Test
        void relationMalformadaNaoAlteraOCache() {
            feed(Payloads.ordersRelation());
            ByteBuffer broken = Payloads.relation(ORDERS_OID, "shop", "orders", 'z', Col.key("id", INT8));

            assertThatThrownBy(() -> feed(broken)).isInstanceOf(DecodingException.class);

            assertThat(decoder.relation(ORDERS_OID).orElseThrow().columns()).hasSize(4);
        }
    }
}