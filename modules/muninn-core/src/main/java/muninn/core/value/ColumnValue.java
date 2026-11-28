package muninn.core.value;

import java.util.Objects;

public sealed interface ColumnValue {

    Null NULL = new Null();
    UnchangedToast UNCHANGED_TOAST = new UnchangedToast();

    static Text text(String raw, int typeOid) {
        return new Text(raw, typeOid);
    }

    record Null() implements ColumnValue {
        @Override
        public String toString() {
            return "NULL";
        }
    }

    record UnchangedToast() implements ColumnValue {
        @Override
        public String toString() {
            return "UNCHANGED_TOAST";
        }
    }

    record Text(String raw, int typeOid) implements ColumnValue {
        public Text {
            Objects.requireNonNull(raw, "raw");
        }
    }
}