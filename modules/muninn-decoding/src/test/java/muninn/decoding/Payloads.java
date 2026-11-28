package muninn.decoding;

import java.nio.ByteBuffer;

final class Payloads {

    static final long ORDERS_OID = 16_400L;

    static final int INT8 = 20;
    static final int TEXT = 25;
    static final int TIMESTAMPTZ = 1184;
    static final int NUMERIC = 1700;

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