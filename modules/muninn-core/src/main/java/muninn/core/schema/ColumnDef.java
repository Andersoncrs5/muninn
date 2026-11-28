package muninn.core.schema;

import java.util.Objects;

public record ColumnDef(String name, int typeOid, int typeModifier, boolean key) {

    public ColumnDef {
        Objects.requireNonNull(name, "name");
        if (name.isEmpty()) {
            throw new IllegalArgumentException("Name of column is empty");
        }
    }
}