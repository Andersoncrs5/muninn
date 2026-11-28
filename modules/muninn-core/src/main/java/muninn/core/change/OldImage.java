package muninn.core.change;

import muninn.core.value.ColumnValue;

import java.util.Objects;

public sealed interface OldImage {

    None NONE = new None();

    record None() implements OldImage {
    }

    record Key(Row row) implements OldImage {

        public Key {
            Objects.requireNonNull(row, "row");
        }

        public ColumnValue get(String column) {
            if (!row.relation().column(column).key()) {
                throw new IllegalArgumentException("Coluna '" + column + "' não faz parte da chave de "
                        + row.relation().qualifiedName() + "; na imagem 'K' ela não foi enviada");
            }
            return row.get(column);
        }
    }

    record Full(Row row) implements OldImage {

        public Full {
            Objects.requireNonNull(row, "row");
        }
    }
}