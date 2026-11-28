package muninn.core.schema;

import java.util.HashSet;
import java.util.List;
import java.util.Objects;

public record RelationSchema(long relationId,
                             String namespace,
                             String name,
                             ReplicaIdentity replicaIdentity,
                             List<ColumnDef> columns) {

    public RelationSchema {
        Objects.requireNonNull(namespace, "namespace");
        Objects.requireNonNull(name, "name");
        Objects.requireNonNull(replicaIdentity, "replicaIdentity");
        columns = List.copyOf(columns);

        var seen = new HashSet<String>();
        for (ColumnDef column : columns) {
            if (!seen.add(column.name())) {
                throw new IllegalArgumentException("Coluna duplicada em " + namespace + "." + name + ": " + column.name());
            }
        }
    }

    public String qualifiedName() {
        return namespace + "." + name;
    }

    public int indexOf(String column) {
        for (int i = 0; i < columns.size(); i++) {
            if (columns.get(i).name().equals(column)) {
                return i;
            }
        }
        throw new IllegalArgumentException("Coluna inexistente em " + qualifiedName() + ": " + column);
    }

    public ColumnDef column(String column) {
        return columns.get(indexOf(column));
    }

    public List<ColumnDef> keyColumns() {
        return columns.stream().filter(ColumnDef::key).toList();
    }
}