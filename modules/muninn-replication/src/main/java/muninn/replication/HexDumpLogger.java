package muninn.replication;

import lombok.extern.slf4j.Slf4j;
import muninn.core.lsn.Lsn;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.ByteBuffer;

public final class HexDumpLogger implements RawMessageHandler {


    private static final int MAX_BYTES = 256;
    private static final Logger log = LoggerFactory.getLogger(HexDumpLogger.class);

    @Override
    public void onMessage(Lsn lsn, ByteBuffer payload) {
        char type = payload.hasRemaining() ? (char) payload.get(payload.position()) : '?';
        log.info("lsn={} tipo={} ({}) bytes={}\n{}",
                lsn, type, describe(type), payload.remaining(), HexDump.format(payload, MAX_BYTES));
    }

    private static String describe(char type) {
        return switch (type) {
            case 'B' -> "Begin";
            case 'C' -> "Commit";
            case 'R' -> "Relation";
            case 'I' -> "Insert";
            case 'U' -> "Update";
            case 'D' -> "Delete";
            case 'T' -> "Truncate";
            case 'O' -> "Origin";
            case 'Y' -> "Type";
            case 'M' -> "Message";
            default -> "desconhecido";
        };
    }
}