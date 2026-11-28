package muninn.core;

import muninn.core.change.Row;
import muninn.core.schema.ColumnDef;
import muninn.core.schema.RelationSchema;
import muninn.core.schema.ReplicaIdentity;
import muninn.core.value.ColumnValue;
import muninn.core.value.PgType;

import java.util.List;

/** shop.orders simplificada, para testes do modelo. */
public final class Fixtures {

    private Fixtures() {
    }

    public static RelationSchema orders() {
        return new RelationSchema(16_400L, "shop", "orders", ReplicaIdentity.DEFAULT, List.of(
                new ColumnDef("id", PgType.INT8.oid(), -1, true),
                new ColumnDef("customer_id", PgType.INT8.oid(), -1, false),
                new ColumnDef("status", PgType.TEXT.oid(), -1, false),
                new ColumnDef("updated_at", PgType.TIMESTAMPTZ.oid(), -1, false)));
    }

    public static Row order(long id, String status) {
        return new Row(orders(), List.of(
                ColumnValue.text(Long.toString(id), PgType.INT8.oid()),
                ColumnValue.text("1", PgType.INT8.oid()),
                ColumnValue.text(status, PgType.TEXT.oid()),
                ColumnValue.text("2026-11-28 13:00:00+00", PgType.TIMESTAMPTZ.oid())));
    }

    /** Imagem 'K': só a chave tem valor, o resto chega como NULL. */
    public static Row orderKey(long id) {
        return new Row(orders(), List.of(
                ColumnValue.text(Long.toString(id), PgType.INT8.oid()),
                ColumnValue.NULL, ColumnValue.NULL, ColumnValue.NULL));
    }
}