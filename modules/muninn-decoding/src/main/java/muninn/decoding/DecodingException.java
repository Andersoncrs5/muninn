package muninn.decoding;

import muninn.core.lsn.Lsn;

/**
 * Failed to decode a message, with context: type and LSN from the header.

 * Protocol error: drops the stream, does not go to the DLQ.

 * <p>
 * The LSN is from the XLogData header: 0/0 in Relation/Type (finding of Phase 0).
 */
public class DecodingException extends RuntimeException {

    private final char messageType;
    private final Lsn walLsn;

    public DecodingException(char messageType, Lsn walLsn, String detail, Throwable cause) {
        super("Falha ao decodificar '" + messageType + "' (" + MessageType.describe(messageType)
                + ") em lsn=" + walLsn + ": " + detail, cause);
        this.messageType = messageType;
        this.walLsn = walLsn;
    }

    public char messageType() {
        return messageType;
    }

    public Lsn walLsn() {
        return walLsn;
    }
}