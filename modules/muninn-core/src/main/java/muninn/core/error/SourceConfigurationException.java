package muninn.core.error;

/**
 * A origem não está configurada como o conector exige (wal_level, publication, slot incompatível).
 * Não é transitória: tentar de novo não resolve, e a aplicação deve parar com a mensagem.
 */
public class SourceConfigurationException extends RuntimeException {

    public SourceConfigurationException(String message) {
        super(message);
    }

    public SourceConfigurationException(String message, Throwable cause) {
        super(message, cause);
    }
}