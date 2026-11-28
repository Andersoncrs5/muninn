package muninn.core.value;

/**
 * O DADO não pôde ser convertido. Erro de dado (vai para a DLQ no F5),
 * nunca de programação. Selada: só existem estes dois casos.
 */
public abstract sealed class DataConversionException extends RuntimeException
        permits UnsupportedTypeException, UnrepresentableValueException {

    private final int typeOid;

    protected DataConversionException(String message, int typeOid, Throwable cause) {
        super(message, cause);
        this.typeOid = typeOid;
    }

    public int typeOid() {
        return typeOid;
    }
}