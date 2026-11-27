package muninn.core.lsn;

import java.util.Objects;
import java.util.regex.Pattern;

public record Lsn(long value) implements Comparable<Lsn> {

    /** {@code 0/0}: o InvalidXLogRecPtr of Postgres. */
    public static final Lsn INVALID = new Lsn(0L);

    private static final Pattern TEXT_FORMAT = Pattern.compile("^[0-9A-Fa-f]{1,8}/[0-9A-Fa-f]{1,8}$");
    private static final long LOW_MASK = 0xFFFF_FFFFL;

    public static Lsn of(long value) {
        return new Lsn(value);
    }

    /**
     * Converts Postgres text into {@link Lsn}.
     * @throws IllegalArgumentException if the text is not in the format {@code X/X}
     */
    public static Lsn parse(String text) {
        Objects.requireNonNull(text, "text");
        if (!TEXT_FORMAT.matcher(text).matches()) {
            throw new IllegalArgumentException("Invalid LSN: '" + text + "'. Expected format: XXXXXXXX/XXXXXXXX");
        }
        int slash = text.indexOf('/');
        long high = Long.parseLong(text, 0, slash, 16);
        long low = Long.parseLong(text, slash + 1, text.length(), 16);
        return new Lsn((high << 32) | low);
    }

    public long asLong() {
        return value;
    }

    public boolean isValid() {
        return value != 0L;
    }

    public boolean isBefore(Lsn other) {
        return compareTo(other) < 0;
    }

    public boolean isAfter(Lsn other) {
        return compareTo(other) > 0;
    }

    public long bytesSince(Lsn earlier) {
        Objects.requireNonNull(earlier, "earlier");
        if (earlier.isAfter(this)) {
            throw new IllegalArgumentException(earlier + " é posterior a " + this);
        }
        return value - earlier.value;
    }

    @Override
    public int compareTo(Lsn other) {
        return Long.compareUnsigned(value, other.value);
    }

    public String toString() {
        return String.format("%X/%X", value >>> 32, value & LOW_MASK);
    }
}