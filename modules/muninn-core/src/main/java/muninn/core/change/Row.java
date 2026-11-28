package muninn.core.change;

import muninn.core.schema.RelationSchema;
import muninn.core.value.ColumnValue;

import java.util.List;
import java.util.Objects;

public record Row(RelationSchema relation, List<ColumnValue> values) {

    public Row {
        Objects.requireNonNull(relation, "relation");
        values = List.copyOf(values);
        if (values.size() != relation.columns().size()) {
            throw new IllegalArgumentException("Tupla com " + values.size() + " valores para "
                    + relation.qualifiedName() + ", que tem " + relation.columns().size() + " colunas");
        }
    }

    public ColumnValue get(int index) {
        return values.get(index);
    }

    public ColumnValue get(String column) {
        return values.get(relation.indexOf(column));
    }

    public boolean hasUnchangedToast() {
        return values.stream().anyMatch(ColumnValue.UnchangedToast.class::isInstance);
    }
}