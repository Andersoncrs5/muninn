package muninn.core.value;

import muninn.core.value.ColumnValue.Text;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeFormatterBuilder;
import java.time.format.DateTimeParseException;
import java.time.format.ResolverStyle;
import java.time.format.SignStyle;
import java.time.temporal.ChronoField;
import java.time.temporal.TemporalQuery;
import java.util.HexFormat;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/**
 * Typed conversion of {@link ColumnValue} (ADR 0009). JDK only.

 * <p>
 * Assumes parameters fixed in the replication session: TimeZone UTC, DateStyle ISO,

 * bytea_output hex. Text outside this format becomes {@link UnrepresentableValueException},

 * never an incorrect value.

 * <p>
 * SQL NULL becomes {@code null}. Converting {@link ColumnValue.UnchangedToast} is a programming error.

 */
public final class PgTypes {

    private static final Set<String> SPECIAL_NUMERIC = Set.of("NaN", "Infinity", "-Infinity");

    /** yyyy-MM-dd; anos com mais de 4 dígitos (o Postgres vai até 294276). */
    private static final DateTimeFormatter DATE = new DateTimeFormatterBuilder()
            .appendValue(ChronoField.YEAR, 4, 10, SignStyle.NORMAL)
            .appendLiteral('-')
            .appendValue(ChronoField.MONTH_OF_YEAR, 2)
            .appendLiteral('-')
            .appendValue(ChronoField.DAY_OF_MONTH, 2)
            .toFormatter()
            .withResolverStyle(ResolverStyle.STRICT);

    /** yyyy-MM-dd HH:mm:ss[.ffffff]; o Postgres omite a fração quando é zero. */
    private static final DateTimeFormatter TIMESTAMP = new DateTimeFormatterBuilder()
            .append(DATE)
            .appendLiteral(' ')
            .appendValue(ChronoField.HOUR_OF_DAY, 2)
            .appendLiteral(':')
            .appendValue(ChronoField.MINUTE_OF_HOUR, 2)
            .appendLiteral(':')
            .appendValue(ChronoField.SECOND_OF_MINUTE, 2)
            .optionalStart()
            .appendFraction(ChronoField.NANO_OF_SECOND, 1, 6, true)
            .optionalEnd()
            .toFormatter()
            .withResolverStyle(ResolverStyle.STRICT);

    /** TIMESTAMP + offset "+00", "-03", "+05:30" (minutos e segundos só se não-zero). */
    private static final DateTimeFormatter TIMESTAMPTZ = new DateTimeFormatterBuilder()
            .append(TIMESTAMP)
            .appendOffset("+HH:mm:ss", "Z")
            .toFormatter()
            .withResolverStyle(ResolverStyle.STRICT);

    private PgTypes() {
    }

    public static Boolean asBoolean(ColumnValue value) {
        Text text = accept(value, "Boolean", PgType.BOOL);
        if (text == null) {
            return null;
        }
        return switch (text.raw()) {
            case "t" -> Boolean.TRUE;
            case "f" -> Boolean.FALSE;
            default -> throw invalid(text, null);
        };
    }

    public static Integer asInt(ColumnValue value) {
        Text text = accept(value, "Integer", PgType.INT2, PgType.INT4);
        if (text == null) {
            return null;
        }
        try {
            return Integer.valueOf(text.raw());
        } catch (NumberFormatException e) {
            throw invalid(text, e);
        }
    }

    public static Long asLong(ColumnValue value) {
        Text text = accept(value, "Long", PgType.INT2, PgType.INT4, PgType.INT8);
        if (text == null) {
            return null;
        }
        try {
            return Long.valueOf(text.raw());
        } catch (NumberFormatException e) {
            throw invalid(text, e);
        }
    }

    /** Preserva a escala: "12.50" vira BigDecimal com scale 2. */
    public static BigDecimal asBigDecimal(ColumnValue value) {
        Text text = accept(value, "BigDecimal", PgType.NUMERIC, PgType.INT2, PgType.INT4, PgType.INT8);
        if (text == null) {
            return null;
        }
        if (SPECIAL_NUMERIC.contains(text.raw())) {
            throw new UnrepresentableValueException(PgType.NUMERIC, text.raw(),
                    "BigDecimal não representa NaN nem infinito");
        }
        try {
            return new BigDecimal(text.raw());
        } catch (NumberFormatException e) {
            throw invalid(text, e);
        }
    }

    public static String asString(ColumnValue value) {
        Text text = accept(value, "String", PgType.TEXT, PgType.VARCHAR);
        return text == null ? null : text.raw();
    }

    /** jsonb como String: o parse fica com quem consome (ADR 0009). */
    public static String asJson(ColumnValue value) {
        Text text = accept(value, "JSON", PgType.JSONB);
        return text == null ? null : text.raw();
    }
//
//    public static JsonNode asJsonNode(
//            ColumnValue value,
//            ObjectMapper mapper
//    ) {
//        String json = PgTypes.asJson(value);
//
//        if (json == null) {
//            return null;
//        }
//
//        try {
//            return mapper.readTree(json);
//        } catch (JsonProcessingException e) {
//            throw new IllegalArgumentException(
//                    "Invalid JSON value: " + json,
//                    e
//            );
//        }
//    }

    public static UUID asUuid(ColumnValue value) {
        Text text = accept(value, "UUID", PgType.UUID);
        if (text == null) {
            return null;
        }
        try {
            return UUID.fromString(text.raw());
        } catch (IllegalArgumentException e) {
            throw invalid(text, e);
        }
    }

    public static Instant asInstant(ColumnValue value) {
        Text text = accept(value, "Instant", PgType.TIMESTAMPTZ);
        return text == null ? null : temporal(text, TIMESTAMPTZ, OffsetDateTime::from).toInstant();
    }

    public static LocalDateTime asLocalDateTime(ColumnValue value) {
        Text text = accept(value, "LocalDateTime", PgType.TIMESTAMP);
        return text == null ? null : temporal(text, TIMESTAMP, LocalDateTime::from);
    }

    public static LocalDate asLocalDate(ColumnValue value) {
        Text text = accept(value, "LocalDate", PgType.DATE);
        return text == null ? null : temporal(text, DATE, LocalDate::from);
    }

    /** bytea em hex ("\x0a0b"). Formato escape indica que a sessão não está fixada. */
    public static byte[] asBytes(ColumnValue value) {
        Text text = accept(value, "byte[]", PgType.BYTEA);
        if (text == null) {
            return null;
        }
        String raw = text.raw();
        if (!raw.startsWith("\\x")) {
            throw new UnrepresentableValueException(PgType.BYTEA, raw, "esperado bytea_output = hex");
        }
        try {
            return HexFormat.of().parseHex(raw, 2, raw.length());
        } catch (IllegalArgumentException e) {
            throw invalid(text, e);
        }
    }

    public static Object toJava(ColumnValue value) {
        Objects.requireNonNull(value, "value");
        return switch (value) {
            case ColumnValue.Null _ -> null;
            case ColumnValue.UnchangedToast _ -> throw unchangedToast("Object");
            case Text text -> switch (type(text)) {
                case BOOL -> asBoolean(text);
                case INT2, INT4 -> asInt(text);
                case INT8 -> asLong(text);
                case NUMERIC -> asBigDecimal(text);
                case TEXT, VARCHAR -> asString(text);
                case JSONB -> asJson(text);
                case UUID -> asUuid(text);
                case TIMESTAMPTZ -> asInstant(text);
                case TIMESTAMP -> asLocalDateTime(text);
                case DATE -> asLocalDate(text);
                case BYTEA -> asBytes(text);
            };
        };
    }

    // ---------------------------------------------------------------- internos

    private static Text accept(ColumnValue value, String target, PgType... accepted) {
        Objects.requireNonNull(value, "value");
        return switch (value) {
            case ColumnValue.Null _ -> null;
            case ColumnValue.UnchangedToast _ -> throw unchangedToast(target);
            case Text text -> {
                PgType type = type(text);
                if (!List.of(accepted).contains(type)) {
                    throw new IllegalArgumentException(
                            "Coluna do tipo " + type.pgName() + " não converte para " + target);
                }
                yield text;
            }
        };
    }

    private static PgType type(Text text) {
        return PgType.fromOid(text.typeOid())
                .orElseThrow(() -> new UnsupportedTypeException(text.typeOid()));
    }

    private static <T> T temporal(Text text, DateTimeFormatter formatter, TemporalQuery<T> query) {
        String raw = text.raw();
        if (raw.equals("infinity") || raw.equals("-infinity")) {
            throw new UnrepresentableValueException(type(text), raw, "java.time não representa infinito");
        }
        if (raw.endsWith(" BC")) {
            throw new UnrepresentableValueException(type(text), raw, "datas antes de Cristo não são suportadas");
        }
        try {
            return formatter.parse(raw, query);
        } catch (DateTimeParseException e) {
            throw invalid(text, e);
        }
    }

    private static UnrepresentableValueException invalid(Text text, Throwable cause) {
        return new UnrepresentableValueException(type(text), text.raw(),
                "texto fora do formato esperado; parâmetros da sessão alterados?", cause);
    }

    private static IllegalStateException unchangedToast(String target) {
        return new IllegalStateException("Valor TOAST não alterado não tem conteúdo: "
                + "trate UnchangedToast antes de converter para " + target);
    }
}