package muninn.decoding;

public class MalformedMessageException extends RuntimeException {

    private final int offset;

    public MalformedMessageException(int offset, String detail) {
        super("Mensagem malformada no offset " + offset + ": " + detail);
        this.offset = offset;
    }

    public MalformedMessageException(int offset, String detail, Throwable cause) {
        super("Mensagem malformada no offset " + offset + ": " + detail, cause);
        this.offset = offset;
    }

    public int offset() {
        return offset;
    }
}