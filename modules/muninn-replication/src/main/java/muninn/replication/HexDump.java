package muninn.replication;

import java.nio.ByteBuffer;
import java.util.HexFormat;

public final class HexDump {

    private static final int BYTES_PER_LINE = 16;
    private static final HexFormat HEX = HexFormat.of();

    private HexDump() {
    }

    public static String format(ByteBuffer buffer, int maxBytes) {
        ByteBuffer view = buffer.duplicate();
        byte[] bytes = new byte[view.remaining()];
        view.get(bytes);
        return format(bytes, maxBytes);
    }

    public static String format(byte[] bytes, int maxBytes) {
        int shown = Math.min(bytes.length, maxBytes);
        StringBuilder sb = new StringBuilder();

        for (int offset = 0; offset < shown; offset += BYTES_PER_LINE) {
            sb.append("%08x  ".formatted(offset));

            for (int i = 0; i < BYTES_PER_LINE; i++) {
                int idx = offset + i;
                sb.append(idx < shown ? HEX.toHexDigits(bytes[idx]) + " " : "   ");
                if (i == 7) {
                    sb.append(' ');
                }
            }

            sb.append(" |");
            for (int i = 0; i < BYTES_PER_LINE && offset + i < shown; i++) {
                byte b = bytes[offset + i];
                sb.append(b >= 0x20 && b < 0x7f ? (char) b : '.');
            }
            sb.append('|');

            if (offset + BYTES_PER_LINE < shown) {
                sb.append('\n');
            }
        }

        if (bytes.length > shown) {
            sb.append("\n... (").append(bytes.length - shown).append(" bytes omitidos)");
        }
        return sb.toString();
    }
}