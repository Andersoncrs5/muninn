package muninn.core.value;

import java.util.Arrays;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import java.util.stream.Collectors;

public enum PgType {

    BOOL(16, "bool"),
    BYTEA(17, "bytea"),
    INT8(20, "int8"),
    INT2(21, "int2"),
    INT4(23, "int4"),
    TEXT(25, "text"),
    VARCHAR(1043, "varchar"),
    DATE(1082, "date"),
    TIMESTAMP(1114, "timestamp"),
    TIMESTAMPTZ(1184, "timestamptz"),
    NUMERIC(1700, "numeric"),
    UUID(2950, "uuid"),
    JSONB(3802, "jsonb");

    private static final Map<Integer, PgType> BY_OID = Arrays.stream(values())
            .collect(Collectors.toUnmodifiableMap(PgType::oid, Function.identity()));

    private final int oid;
    private final String pgName;

    PgType(int oid, String pgName) {
        this.oid = oid;
        this.pgName = pgName;
    }

    public static Optional<PgType> fromOid(int oid) {
        return Optional.ofNullable(BY_OID.get(oid));
    }

    public int oid() {
        return oid;
    }

    public String pgName() {
        return pgName;
    }
}