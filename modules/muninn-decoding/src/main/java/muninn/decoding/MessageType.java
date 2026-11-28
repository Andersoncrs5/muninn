package muninn.decoding;

import java.util.Optional;

/** Tipos de mensagem do pgoutput, protocolo v1. */
public enum MessageType {

    BEGIN('B', "Begin"),
    COMMIT('C', "Commit"),
    ORIGIN('O', "Origin"),
    RELATION('R', "Relation"),
    TYPE('Y', "Type"),
    INSERT('I', "Insert"),
    UPDATE('U', "Update"),
    DELETE('D', "Delete"),
    TRUNCATE('T', "Truncate");

    private final char code;
    private final String label;

    MessageType(char code, String label) {
        this.code = code;
        this.label = label;
    }

    public static Optional<MessageType> fromCode(char code) {
        for (MessageType type : values()) {
            if (type.code == code) {
                return Optional.of(type);
            }
        }
        return Optional.empty();
    }

    public static String describe(char code) {
        return fromCode(code).map(MessageType::label).orElse("desconhecido");
    }

    public char code() {
        return code;
    }

    public String label() {
        return label;
    }
}