package muninn.testkit.oracle;

import muninn.testkit.oracle.OracleEvent.Begin;
import muninn.testkit.oracle.OracleEvent.Change;
import muninn.testkit.oracle.OracleEvent.Commit;
import muninn.testkit.oracle.OracleEvent.Field;
import muninn.testkit.oracle.OracleEvent.Operation;
import muninn.testkit.oracle.OracleEvent.Truncate;
import muninn.testkit.oracle.OracleEvent.Value;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import java.util.OptionalLong;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class TestDecodingDecoderTest {

    private static Change change(String line) {
        return (Change) TestDecodingDecoder.parse(line);
    }

    @Nested
    class Transacoes {

        @Test
        void beginECommitComESemXid() {
            assertThat(TestDecodingDecoder.parse("BEGIN 766")).isEqualTo(new Begin(OptionalLong.of(766)));
            assertThat(TestDecodingDecoder.parse("BEGIN")).isEqualTo(new Begin(OptionalLong.empty()));
            assertThat(TestDecodingDecoder.parse("COMMIT 766")).isEqualTo(new Commit(OptionalLong.of(766)));
        }

        @Test
        void commitComTimestamp() {
            assertThat(TestDecodingDecoder.parse("COMMIT 766 (at 2026-11-28 13:00:00.123+00)"))
                    .isEqualTo(new Commit(OptionalLong.of(766)));
        }
    }

    @Nested
    class Valores {

        @Test
        void insertComNumeroTextoBooleanoENull() {
            Change insert = change("table public.t: INSERT: id[bigint]:1 name[text]:'O''Brien' "
                    + "flag[boolean]:true note[text]:null");

            assertThat(insert.table()).isEqualTo("public.t");
            assertThat(insert.operation()).isEqualTo(Operation.INSERT);
            assertThat(insert.oldKey()).isEmpty();
            assertThat(insert.newTuple()).containsExactly(
                    new Field("id", "bigint", new Value.Literal("1", false)),
                    new Field("name", "text", new Value.Literal("O'Brien", true)),
                    new Field("flag", "boolean", new Value.Literal("true", false)),
                    new Field("note", "text", Value.NULL));
        }

        @Test
        void stringNullEntreAspasNaoENull() {
            Change insert = change("table public.t: INSERT: name[text]:'null'");

            assertThat(insert.newField("name").orElseThrow().value()).isEqualTo(new Value.Literal("null", true));
        }

        @Test
        void textoComEspacosEDoisPontosDentroDasAspas() {
            Change insert = change("table public.t: INSERT: name[text]:'a b: c' id[bigint]:2");

            assertThat(insert.newTuple()).extracting(Field::value).containsExactly(
                    new Value.Literal("a b: c", true), new Value.Literal("2", false));
        }

        @Test
        void tipoComEspacosEArray() {
            Change insert = change("table public.t: INSERT: at[timestamp with time zone]:'2026-11-28 13:00:00+00' "
                    + "tags[text[]]:'{a,b}'");

            assertThat(insert.newTuple()).extracting(Field::type)
                    .containsExactly("timestamp with time zone", "text[]");
            assertThat(insert.newField("tags").orElseThrow().value()).isEqualTo(new Value.Literal("{a,b}", true));
        }

        @Test
        void stringVazia() {
            assertThat(change("table public.t: INSERT: name[text]:''").newField("name").orElseThrow().value())
                    .isEqualTo(new Value.Literal("", true));
        }

        @Test
        void toastNaoAlterado() {
            Change update = change("table public.t: UPDATE: id[bigint]:1 note[text]:unchanged-toast-datum");

            assertThat(update.newField("note").orElseThrow().value()).isEqualTo(Value.UNCHANGED_TOAST);
        }
    }

    @Nested
    class ImagensAntigas {

        @Test
        void updateSemOldKey() {
            Change update = change("table public.t: UPDATE: id[bigint]:1 name[text]:'b'");

            assertThat(update.oldKey()).isEmpty();
            assertThat(update.newTuple()).hasSize(2);
        }

        @Test
        void updateComOldKey() {
            Change update = change("table public.t: UPDATE: old-key: id[bigint]:1 new-tuple: id[bigint]:2 name[text]:'a'");

            assertThat(update.oldKey()).containsExactly(new Field("id", "bigint", new Value.Literal("1", false)));
            assertThat(update.newTuple()).extracting(Field::column).containsExactly("id", "name");
        }

        @Test
        void marcadorDentroDeUmLiteralNaoSeparaAsImagens() {
            Change update = change("table public.t: UPDATE: old-key: id[bigint]:1 name[text]:'x new-tuple: y' "
                    + "new-tuple: id[bigint]:1 name[text]:'z'");

            assertThat(update.oldField("name").orElseThrow().value())
                    .isEqualTo(new Value.Literal("x new-tuple: y", true));
            assertThat(update.newField("name").orElseThrow().value()).isEqualTo(new Value.Literal("z", true));
        }

        @Test
        void deleteVaiParaOldKey() {
            Change delete = change("table public.t: DELETE: id[bigint]:1");

            assertThat(delete.oldKey()).hasSize(1);
            assertThat(delete.newTuple()).isEmpty();
        }

        @Test
        void semDadosDeTupla() {
            Change delete = change("table public.t: DELETE: (no-tuple-data)");

            assertThat(delete.oldKey()).isEmpty();
            assertThat(delete.newTuple()).isEmpty();
        }
    }

    @Nested
    class Truncates {

        @Test
        void semFlags() {
            assertThat(TestDecodingDecoder.parse("table public.t: TRUNCATE: (no-flags)"))
                    .isEqualTo(new Truncate(java.util.List.of("public.t"), false, false));
        }

        @Test
        void variasTabelasComRestartECascade() {
            assertThat(TestDecodingDecoder.parse("table shop.customers, shop.orders: TRUNCATE: restart_seqs cascade"))
                    .isEqualTo(new Truncate(java.util.List.of("shop.customers", "shop.orders"), true, true));
        }

        @Test
        void flagDesconhecida() {
            assertThatThrownBy(() -> TestDecodingDecoder.parse("table public.t: TRUNCATE: nuke"))
                    .hasMessageContaining("Flag de TRUNCATE desconhecida 'nuke'");
        }
    }

    @Nested
    class Invalidas {

        @Test
        void linhaDesconhecida() {
            assertThatThrownBy(() -> TestDecodingDecoder.parse("message: transactional: 1 prefix: x"))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("não reconhecida");
        }

        @Test
        void aspasSemFechamento() {
            assertThatThrownBy(() -> change("table public.t: INSERT: name[text]:'abc"))
                    .hasMessageContaining("sem fechamento");
        }

        @Test
        void oldKeySemNewTuple() {
            assertThatThrownBy(() -> change("table public.t: UPDATE: old-key: id[bigint]:1"))
                    .hasMessageContaining("esperado 'new-tuple:'");
        }

        @Test
        void campoForaDoFormato() {
            assertThatThrownBy(() -> change("table public.t: INSERT: id=1"))
                    .hasMessageContaining("coluna[tipo]:valor");
        }
    }
}