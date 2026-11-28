package muninn.testkit.oracle;

import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalLong;

/**
 * O que o test_decoding diz, sem interpretação. Modelo PRÓPRIO, propositalmente
 * independente do ChangeEvent do core: um oráculo que compartilha o modelo do sujeito
 * esconde os erros desse modelo.
 */
public sealed interface OracleEvent {

    record Begin(OptionalLong xid) implements OracleEvent {
    }

    record Commit(OptionalLong xid) implements OracleEvent {
    }

    enum Operation { INSERT, UPDATE, DELETE }

    /**
     * @param oldKey   UPDATE: o que veio após "old-key:"; DELETE: a tupla impressa. Colunas NULL são
     *                 omitidas pelo test_decoding nessa imagem. Vazia se não houver.
     * @param newTuple INSERT e UPDATE. Vazia em DELETE.
     */
    record Change(String table, Operation operation, List<Field> oldKey, List<Field> newTuple)
            implements OracleEvent {

        public Change {
            Objects.requireNonNull(table, "table");
            Objects.requireNonNull(operation, "operation");
            oldKey = List.copyOf(oldKey);
            newTuple = List.copyOf(newTuple);
        }

        public Optional<Field> newField(String column) {
            return newTuple.stream().filter(field -> field.column().equals(column)).findFirst();
        }

        public Optional<Field> oldField(String column) {
            return oldKey.stream().filter(field -> field.column().equals(column)).findFirst();
        }
    }

    record Truncate(List<String> tables, boolean cascade, boolean restartIdentity) implements OracleEvent {
        public Truncate {
            tables = List.copyOf(tables);
        }
    }

    /** {@code coluna[tipo]:valor}. O tipo é o nome dado pelo Postgres (ex.: "timestamp with time zone"). */
    record Field(String column, String type, Value value) {
    }

    sealed interface Value {

        Null NULL = new Null();
        UnchangedToast UNCHANGED_TOAST = new UnchangedToast();

        /** {@code null} sem aspas. */
        record Null() implements Value {
        }

        /** {@code unchanged-toast-datum}. */
        record UnchangedToast() implements Value {
        }

        /**
         * @param text   já sem aspas e com '' desfeito
         * @param quoted se veio entre aspas (texto, datas) ou cru (números, booleanos)
         */
        record Literal(String text, boolean quoted) implements Value {
            public Literal {
                Objects.requireNonNull(text, "text");
            }
        }
    }
}