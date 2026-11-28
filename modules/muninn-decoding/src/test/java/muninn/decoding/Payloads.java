package muninn.decoding;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

final class Payloads {

    static final long ORDERS_OID = 16_400L;

    static final int INT8 = 20;
    static final int TEXT = 25;
    static final int TIMESTAMPTZ = 1184;
    static final int NUMERIC = 1700;

    static final long CUSTOMERS_OID = 16_390L;

    static ByteBuffer customersRelation() {
        return relation(CUSTOMERS_OID, "shop", "customers", 'd',
                Col.key("id", INT8),
                Col.of("name", TEXT));
    }

    static ByteBuffer truncate(int options, long... oids) {
        PgWire wire = PgWire.message().type('T').int32(oids.length).int8(options);
        for (long oid : oids) {
            wire.int32((int) oid);
        }
        return wire.buffer();
    }

    static ByteBuffer origin(long originCommitLsn, String name) {
        return PgWire.message().type('O').int64(originCommitLsn).cstring(name).buffer();
    }

    static ByteBuffer type(int oid, String namespace, String name) {
        return PgWire.message().type('Y').int32(oid).cstring(namespace).cstring(name).buffer();
    }

    /** TupleData montado coluna a coluna. */
    static final class Tuple {

        private final List<Consumer<PgWire>> values = new ArrayList<>();

        static Tuple of() {
            return new Tuple();
        }

        Tuple text(String value) {
            byte[] bytes = value.getBytes(StandardCharsets.UTF_8);
            values.add(wire -> wire.type('t').int32(bytes.length).raw(bytes));
            return this;
        }

        Tuple nul() {
            values.add(wire -> wire.type('n'));
            return this;
        }

        Tuple toast() {
            values.add(wire -> wire.type('u'));
            return this;
        }

        Tuple kind(char kind) {
            values.add(wire -> wire.type(kind));
            return this;
        }

        void writeTo(PgWire wire) {
            wire.int16(values.size());
            values.forEach(value -> value.accept(wire));
        }
    }

    static Tuple order(long id, String status) {
        return Tuple.of().text(Long.toString(id)).text("1").text(status).text("2026-11-28 13:00:00+00");
    }

    /** Imagem 'K': só a chave tem valor. */
    static Tuple orderKey(long id) {
        return Tuple.of().text(Long.toString(id)).nul().nul().nul();
    }

    static ByteBuffer insert(long oid, Tuple newTuple) {
        PgWire wire = PgWire.message().type('I').int32((int) oid).type('N');
        newTuple.writeTo(wire);
        return wire.buffer();
    }

    static ByteBuffer update(long oid, Tuple newTuple) {
        PgWire wire = PgWire.message().type('U').int32((int) oid).type('N');
        newTuple.writeTo(wire);
        return wire.buffer();
    }

    static ByteBuffer update(long oid, char oldKind, Tuple oldTuple, Tuple newTuple) {
        PgWire wire = PgWire.message().type('U').int32((int) oid).type(oldKind);
        oldTuple.writeTo(wire);
        wire.type('N');
        newTuple.writeTo(wire);
        return wire.buffer();
    }

    static ByteBuffer delete(long oid, char oldKind, Tuple oldTuple) {
        PgWire wire = PgWire.message().type('D').int32((int) oid).type(oldKind);
        oldTuple.writeTo(wire);
        return wire.buffer();
    }

    private Payloads() {
    }

    record Col(String name, int typeOid, int typeModifier, boolean key) {
        static Col key(String name, int typeOid) {
            return new Col(name, typeOid, -1, true);
        }

        static Col of(String name, int typeOid) {
            return new Col(name, typeOid, -1, false);
        }
    }

    static ByteBuffer begin(long finalLsn, int xid) {
        return PgWire.message().type('B').int64(finalLsn).int64(0L).int32(xid).buffer();
    }

    static ByteBuffer commit(long commitLsn, long endLsn) {
        return PgWire.message().type('C').int8(0).int64(commitLsn).int64(endLsn).int64(0L).buffer();
    }

    static ByteBuffer relation(long oid, String namespace, String name, char identity, Col... columns) {
        PgWire wire = PgWire.message()
                .type('R')
                .int32((int) oid)
                .cstring(namespace)
                .cstring(name)
                .type(identity)
                .int16(columns.length);
        for (Col column : columns) {
            wire.int8(column.key() ? 1 : 0)
                    .cstring(column.name())
                    .int32(column.typeOid())
                    .int32(column.typeModifier());
        }
        return wire.buffer();
    }

    /** shop.orders como o pgoutput descreve. */
    static ByteBuffer ordersRelation() {
        return relation(ORDERS_OID, "shop", "orders", 'd',
                Col.key("id", INT8),
                Col.of("customer_id", INT8),
                Col.of("status", TEXT),
                Col.of("updated_at", TIMESTAMPTZ));
    }
}