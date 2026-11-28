package muninn.core.value;

/**
 * Valor válido no Postgres sem representação fiel em Java (NaN, infinity, datas BC),
 * ou texto fora do formato esperado. Nunca convertemos para "algo parecido".
 */
public final class UnrepresentableValueException extends DataConversionException {

    private static final int MAX_RAW = 64;

    private final String raw;

    public UnrepresentableValueException(PgType type, String raw, String reason) {
        this(type, raw, reason, null);
    }

    public UnrepresentableValueException(PgType type, String raw, String reason, Throwable cause) {
        super("Valor de " + type.pgName() + " não representável (" + reason + "): '" + abbreviate(raw) + "'",
                type.oid(), cause);
        this.raw = raw;
    }

    public String raw() {
        return raw;
    }

    private static String abbreviate(String raw) {
        return raw.length() <= MAX_RAW ? raw : raw.substring(0, MAX_RAW) + "...";
    }
}