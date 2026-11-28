package muninn.testkit.oracle;

import muninn.testkit.oracle.OracleEvent.Change;
import muninn.testkit.oracle.OracleEvent.Field;
import muninn.testkit.oracle.OracleEvent.Operation;
import muninn.testkit.oracle.OracleEvent.Value;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.OptionalLong;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Parser da saída textual do plugin test_decoding (opções include-xids e skip-empty-xacts).
 * Estrito: qualquer linha fora do formato conhecido é erro, nunca é ignorada.
 * <p>
 * Limitação: nomes de coluna com '[' ou espaço (identificadores entre aspas) não são suportados.
 */
public final class TestDecodingDecoder {

    private static final Pattern BEGIN = Pattern.compile("^BEGIN(?: (\\d+))?$");
    private static final Pattern COMMIT = Pattern.compile("^COMMIT(?: (\\d+))?(?: \\(at .+\\))?$");
    private static final Pattern CHANGE = Pattern.compile("^table (.+?): (INSERT|UPDATE|DELETE): (.*)$", Pattern.DOTALL);
    private static final Pattern TRUNCATE = Pattern.compile("^table (.+): TRUNCATE:(.*)$");

    private static final String NO_TUPLE = "(no-tuple-data)";
    private static final String OLD_KEY = "old-key: ";
    private static final String NEW_TUPLE = "new-tuple: ";

    private TestDecodingDecoder() {
    }

    public static OracleEvent parse(String line) {
        Matcher m;
        if ((m = BEGIN.matcher(line)).matches()) {
            return new OracleEvent.Begin(xid(m.group(1)));
        }
        if ((m = COMMIT.matcher(line)).matches()) {
            return new OracleEvent.Commit(xid(m.group(1)));
        }
        if ((m = TRUNCATE.matcher(line)).matches()) {
            return truncate(m.group(1), m.group(2).strip(), line);
        }
        if ((m = CHANGE.matcher(line)).matches()) {
            return change(m.group(1), Operation.valueOf(m.group(2)), m.group(3), line);
        }
        throw new IllegalArgumentException("Linha do test_decoding não reconhecida: " + abbreviate(line));
    }

    // ---------------------------------------------------------------- mensagens

    private static OracleEvent.Truncate truncate(String tables, String flags, String line) {
        boolean cascade = false;
        boolean restart = false;
        if (!flags.equals("(no-flags)")) {
            for (String flag : flags.split(" ")) {
                switch (flag) {
                    case "cascade" -> cascade = true;
                    case "restart_seqs" -> restart = true;
                    default -> throw new IllegalArgumentException(
                            "Flag de TRUNCATE desconhecida '" + flag + "': " + abbreviate(line));
                }
            }
        }
        return new OracleEvent.Truncate(Arrays.asList(tables.split(", ")), cascade, restart);
    }

    private static Change change(String table, Operation operation, String rest, String line) {
        if (rest.equals(NO_TUPLE)) {
            return new Change(table, operation, List.of(), List.of());
        }
        Cursor cursor = new Cursor(rest, line);
        return switch (operation) {
            case INSERT -> new Change(table, operation, List.of(), readFields(cursor, null));
            case DELETE -> new Change(table, operation, readFields(cursor, null), List.of());
            case UPDATE -> {
                if (cursor.consume(OLD_KEY)) {
                    List<Field> oldKey = readFields(cursor, NEW_TUPLE);
                    yield new Change(table, operation, oldKey, readFields(cursor, null));
                }
                yield new Change(table, operation, List.of(), readFields(cursor, null));
            }
        };
    }

    // ---------------------------------------------------------------- campos

    /** Lê campos até o fim ou até o marcador {@code stop} (obrigatório se informado). */
    private static List<Field> readFields(Cursor cursor, String stop) {
        List<Field> fields = new ArrayList<>();
        while (true) {
            cursor.skipSpaces();
            if (cursor.atEnd()) {
                if (stop != null) {
                    throw cursor.error("esperado '" + stop.strip() + "'");
                }
                return fields;
            }
            if (stop != null && cursor.consume(stop)) {
                return fields;
            }
            fields.add(readField(cursor));
        }
    }

    private static Field readField(Cursor cursor) {
        int bracket = cursor.indexOf("[");
        if (bracket < 0) {
            throw cursor.error("esperado 'coluna[tipo]:valor'");
        }
        String column = cursor.take(bracket);
        if (column.isEmpty() || column.contains(" ")) {
            throw cursor.error("nome de coluna inválido '" + column + "'");
        }
        cursor.advance(1);                          // '['
        int typeEnd = cursor.indexOf("]:");         // "integer[]]:" acha o ']' certo
        if (typeEnd < 0) {
            throw cursor.error("tipo sem ']:'");
        }
        String type = cursor.take(typeEnd);
        cursor.advance(2);                          // "]:"
        return new Field(column, type, readValue(cursor));
    }

    private static Value readValue(Cursor cursor) {
        if (cursor.peek() == '\'') {
            return new Value.Literal(cursor.readQuoted(), true);
        }
        String token = cursor.readBare();
        return switch (token) {
            case "null" -> Value.NULL;
            case "unchanged-toast-datum" -> Value.UNCHANGED_TOAST;
            case "" -> throw cursor.error("valor vazio");
            default -> new Value.Literal(token, false);
        };
    }

    // ---------------------------------------------------------------- utilitários

    private static OptionalLong xid(String group) {
        return group == null ? OptionalLong.empty() : OptionalLong.of(Long.parseLong(group));
    }

    private static String abbreviate(String line) {
        return line.length() <= 120 ? line : line.substring(0, 120) + "...";
    }

    /** Posição de leitura sobre o trecho de campos de uma linha. */
    private static final class Cursor {

        private final String text;
        private final String line;
        private int pos;

        Cursor(String text, String line) {
            this.text = text;
            this.line = line;
        }

        boolean atEnd() {
            return pos >= text.length();
        }

        char peek() {
            return atEnd() ? '\0' : text.charAt(pos);
        }

        void skipSpaces() {
            while (!atEnd() && text.charAt(pos) == ' ') {
                pos++;
            }
        }

        boolean consume(String token) {
            if (text.startsWith(token, pos)) {
                pos += token.length();
                return true;
            }
            return false;
        }

        int indexOf(String token) {
            return text.indexOf(token, pos);
        }

        /** Devolve o texto de pos até end e posiciona em end. */
        String take(int end) {
            String value = text.substring(pos, end);
            pos = end;
            return value;
        }

        void advance(int count) {
            pos += count;
        }

        String readBare() {
            int start = pos;
            while (!atEnd() && text.charAt(pos) != ' ') {
                pos++;
            }
            return text.substring(start, pos);
        }

        /** '...' com '' como aspa escapada. */
        String readQuoted() {
            int start = pos;
            pos++; // aspa de abertura
            StringBuilder value = new StringBuilder();
            while (!atEnd()) {
                char ch = text.charAt(pos);
                if (ch == '\'') {
                    if (pos + 1 < text.length() && text.charAt(pos + 1) == '\'') {
                        value.append('\'');
                        pos += 2;
                        continue;
                    }
                    pos++; // aspa de fechamento
                    if (!atEnd() && text.charAt(pos) != ' ') {
                        throw error("lixo após literal entre aspas");
                    }
                    return value.toString();
                }
                value.append(ch);
                pos++;
            }
            pos = start;
            throw error("literal entre aspas sem fechamento");
        }

        IllegalArgumentException error(String detail) {
            return new IllegalArgumentException("test_decoding: " + detail + " na posição " + pos
                    + ": " + abbreviate(line));
        }
    }
}