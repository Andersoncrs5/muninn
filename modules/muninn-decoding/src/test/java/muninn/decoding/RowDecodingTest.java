package muninn.decoding;

import muninn.core.change.ChangeEvent;
import muninn.core.change.ChangeEvent.Begin;
import muninn.core.change.ChangeEvent.Commit;
import muninn.core.change.ChangeEvent.Delete;
import muninn.core.change.ChangeEvent.Insert;
import muninn.core.change.ChangeEvent.Update;
import muninn.core.change.OldImage;
import muninn.core.lsn.Lsn;
import muninn.core.value.ColumnValue;
import muninn.core.value.PgTypes;
import muninn.decoding.Payloads.Col;
import muninn.decoding.Payloads.Tuple;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import java.nio.ByteBuffer;
import java.time.Instant;
import java.util.List;
import java.util.stream.Stream;

import static muninn.decoding.Payloads.INT8;
import static muninn.decoding.Payloads.ORDERS_OID;
import static muninn.decoding.Payloads.TEXT;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class RowDecodingTest {

    private static final Lsn WAL = Lsn.parse("0/199C1B0");

    private final PgOutputDecoder decoder = new PgOutputDecoder();

    private ChangeEvent decode(ByteBuffer payload) {
        return decoder.decode(WAL, payload).orElseThrow();
    }

    private void openOrdersTransaction() {
        decoder.decode(WAL, Payloads.begin(0x100L, 1));
        decoder.decode(Lsn.INVALID, Payloads.ordersRelation());
    }

    @Nested
    class Inserts {

        @BeforeEach
        void setUp() {
            openOrdersTransaction();
        }

        @Test
        void decodificaInsertComTiposDoCache() {
            Insert insert = (Insert) decode(Payloads.insert(ORDERS_OID, Payloads.order(7L, "CREATED")));

            assertThat(insert.relation().qualifiedName()).isEqualTo("shop.orders");
            assertThat(insert.newRow().get("status")).isEqualTo(ColumnValue.text("CREATED", TEXT));
            assertThat(PgTypes.asLong(insert.newRow().get("id"))).isEqualTo(7L);
            assertThat(PgTypes.asInstant(insert.newRow().get("updated_at")))
                    .isEqualTo(Instant.parse("2026-11-28T13:00:00Z"));
        }

        @Test
        void nullEStringVaziaSaoDiferentes() {
            Tuple tuple = Tuple.of().text("7").nul().text("").text("2026-11-28 13:00:00+00");

            Insert insert = (Insert) decode(Payloads.insert(ORDERS_OID, tuple));

            assertThat(insert.newRow().get("customer_id")).isEqualTo(ColumnValue.NULL);
            assertThat(insert.newRow().get("status")).isEqualTo(ColumnValue.text("", TEXT));
        }

        @Test
        void textoUtf8MultibyteUsaOTamanhoEmBytes() {
            Insert insert = (Insert) decode(Payloads.insert(ORDERS_OID, Payloads.order(7L, "Zoë Müller")));

            assertThat(PgTypes.asString(insert.newRow().get("status"))).isEqualTo("Zoë Müller");
        }

        @Test
        void insertComToastNaoAlteradoEErroDeProtocolo() {
            Tuple tuple = Tuple.of().text("7").text("1").toast().text("2026-11-28 13:00:00+00");

            assertThatThrownBy(() -> decode(Payloads.insert(ORDERS_OID, tuple)))
                    .isInstanceOf(DecodingException.class)
                    .hasMessageContaining("'I' (Insert)")
                    .hasMessageContaining("TOAST");
        }
    }

    @Nested
    class Updates {

        @BeforeEach
        void setUp() {
            openOrdersTransaction();
        }

        @Test
        void semImagemAntigaQuandoAChaveNaoMuda() {
            Update update = (Update) decode(Payloads.update(ORDERS_OID, Payloads.order(7L, "PAID")));

            assertThat(update.oldImage()).isEqualTo(OldImage.NONE);
            assertThat(update.newRow().get("status")).isEqualTo(ColumnValue.text("PAID", TEXT));
        }

        @Test
        void imagemDeChaveQuandoAChaveMuda() {
            Update update = (Update) decode(Payloads.update(ORDERS_OID, 'K',
                    Payloads.orderKey(7L), Payloads.order(8L, "PAID")));

            OldImage.Key key = (OldImage.Key) update.oldImage();
            assertThat(PgTypes.asLong(key.get("id"))).isEqualTo(7L);
            assertThatThrownBy(() -> key.get("status")).hasMessageContaining("não foi enviada");
        }

        @Test
        void imagemCompletaComReplicaIdentityFull() {
            Update update = (Update) decode(Payloads.update(ORDERS_OID, 'O',
                    Payloads.order(7L, "CREATED"), Payloads.order(7L, "PAID")));

            OldImage.Full full = (OldImage.Full) update.oldImage();
            assertThat(full.row().get("status")).isEqualTo(ColumnValue.text("CREATED", TEXT));
        }

        @Test
        void toastNaoAlteradoChegaSemConteudo() {
            Tuple tuple = Tuple.of().text("7").text("1").toast().text("2026-11-28 13:00:00+00");

            Update update = (Update) decode(Payloads.update(ORDERS_OID, tuple));

            assertThat(update.newRow().get("status")).isEqualTo(ColumnValue.UNCHANGED_TOAST);
            assertThat(update.newRow().hasUnchangedToast()).isTrue();
        }

        @Test
        void toastNaoAlteradoAceitoNaImagemCompleta() {
            Tuple old = Tuple.of().text("7").text("1").toast().text("2026-11-28 13:00:00+00");

            Update update = (Update) decode(Payloads.update(ORDERS_OID, 'O', old, Payloads.order(7L, "PAID")));

            assertThat(((OldImage.Full) update.oldImage()).row().hasUnchangedToast()).isTrue();
        }

        @Test
        void marcadorInvalido() {
            ByteBuffer payload = PgWire.message().type('U').int32((int) ORDERS_OID).type('X').buffer();

            assertThatThrownBy(() -> decode(payload))
                    .hasMessageContaining("esperado marcador 'N'")
                    .hasMessageContaining("recebido 'X'");
        }

        @Test
        void duasImagensAntigasSaoRejeitadas() {
            PgWire wire = PgWire.message().type('U').int32((int) ORDERS_OID).type('K');
            Payloads.orderKey(7L).writeTo(wire);
            wire.type('O');
            Payloads.order(7L, "PAID").writeTo(wire);

            assertThatThrownBy(() -> decode(wire.buffer())).hasMessageContaining("recebido 'O'");
        }
    }

    @Nested
    class Deletes {

        @BeforeEach
        void setUp() {
            openOrdersTransaction();
        }

        @Test
        void deleteComChave() {
            Delete delete = (Delete) decode(Payloads.delete(ORDERS_OID, 'K', Payloads.orderKey(7L)));

            assertThat(delete.relation().name()).isEqualTo("orders");
            assertThat(PgTypes.asLong(((OldImage.Key) delete.oldImage()).get("id"))).isEqualTo(7L);
        }

        @Test
        void deleteComLinhaInteira() {
            Delete delete = (Delete) decode(Payloads.delete(ORDERS_OID, 'O', Payloads.order(7L, "PAID")));

            assertThat(((OldImage.Full) delete.oldImage()).row().get("status"))
                    .isEqualTo(ColumnValue.text("PAID", TEXT));
        }

        @Test
        void deleteComMarcadorNERejeitado() {
            assertThatThrownBy(() -> decode(Payloads.delete(ORDERS_OID, 'N', Payloads.order(7L, "PAID"))))
                    .hasMessageContaining("'D' (Delete)")
                    .hasMessageContaining("esperado marcador 'K' ou 'O'");
        }
    }

    @Nested
    class Validacoes {

        @Test
        void linhaForaDeTransacao() {
            decoder.decode(Lsn.INVALID, Payloads.ordersRelation());

            assertThatThrownBy(() -> decode(Payloads.insert(ORDERS_OID, Payloads.order(7L, "CREATED"))))
                    .isInstanceOf(DecodingException.class)
                    .hasMessageContaining("fora de transação");
        }

        @Test
        void relacaoSemRelationAnterior() {
            decoder.decode(WAL, Payloads.begin(0x100L, 1));

            assertThatThrownBy(() -> decode(Payloads.insert(ORDERS_OID, Payloads.order(7L, "CREATED"))))
                    .isInstanceOf(DecodingException.class)
                    .hasMessageContaining("relação oid 16400 sem mensagem Relation anterior")
                    .hasMessageContaining("lsn=0/199C1B0");
        }

        @Test
        void resetSemReconexaoFalhaAlto() {
            openOrdersTransaction();
            decoder.reset();
            decoder.decode(WAL, Payloads.begin(0x100L, 1));

            assertThatThrownBy(() -> decode(Payloads.insert(ORDERS_OID, Payloads.order(7L, "CREATED"))))
                    .hasMessageContaining("sem mensagem Relation anterior");
        }

        @Test
        void numeroDeColunasDiferenteDaRelation() {
            openOrdersTransaction();
            Tuple threeColumns = Tuple.of().text("7").text("1").text("PAID");

            assertThatThrownBy(() -> decode(Payloads.insert(ORDERS_OID, threeColumns)))
                    .hasMessageContaining("TupleData com 3 colunas, mas shop.orders tem 4");
        }

        @Test
        void valorBinarioRejeitado() {
            openOrdersTransaction();
            Tuple tuple = Tuple.of().text("7").text("1").kind('b').text("x");

            assertThatThrownBy(() -> decode(Payloads.insert(ORDERS_OID, tuple)))
                    .hasMessageContaining("valor binário na coluna status");
        }

        @Test
        void tipoDeValorDesconhecido() {
            openOrdersTransaction();
            Tuple tuple = Tuple.of().text("7").kind('x').text("PAID").text("2026-11-28 13:00:00+00");

            assertThatThrownBy(() -> decode(Payloads.insert(ORDERS_OID, tuple)))
                    .hasMessageContaining("tipo de valor desconhecido 'x' na coluna customer_id");
        }

        @Test
        void tamanhoDeTextoMaiorQueOPayload() {
            openOrdersTransaction();
            ByteBuffer payload = PgWire.message()
                    .type('I').int32((int) ORDERS_OID).type('N').int16(4)
                    .type('t').int32(100).raw((byte) 'a', (byte) 'b')
                    .buffer();

            assertThatThrownBy(() -> decode(payload))
                    .isInstanceOf(DecodingException.class)
                    .hasCauseInstanceOf(MalformedMessageException.class)
                    .hasMessageContaining("texto UTF-8 de 100 bytes");
        }
    }

    @Test
    void eventoGuardaOEsquemaVigenteNaDecodificacao() {
        openOrdersTransaction();
        Insert before = (Insert) decode(Payloads.insert(ORDERS_OID, Payloads.order(7L, "CREATED")));

        decoder.decode(Lsn.INVALID, Payloads.relation(ORDERS_OID, "shop", "orders", 'd',
                Col.key("id", INT8), Col.of("status", TEXT)));
        Insert after = (Insert) decode(Payloads.insert(ORDERS_OID, Tuple.of().text("8").text("PAID")));

        assertThat(before.relation().columns()).hasSize(4);
        assertThat(after.relation().columns()).hasSize(2);
    }

    @Test
    void transacaoCompletaNaOrdemDoStream() {
        List<ChangeEvent> events = Stream.of(
                        Payloads.begin(0x100L, 766),
                        Payloads.ordersRelation(),
                        Payloads.insert(ORDERS_OID, Payloads.order(7L, "CREATED")),
                        Payloads.update(ORDERS_OID, Payloads.order(7L, "PAID")),
                        Payloads.delete(ORDERS_OID, 'K', Payloads.orderKey(7L)),
                        Payloads.commit(0x100L, 0x130L))
                .map(payload -> decoder.decode(WAL, payload))
                .flatMap(java.util.Optional::stream)
                .toList();

    }
}