package muninn.core.value;

import java.util.Arrays;
import java.util.stream.Collectors;

/** OID fora do conjunto fechado de {@link PgType}. */
public final class UnsupportedTypeException extends DataConversionException {

    private static final String SUPPORTED = Arrays.stream(PgType.values())
            .map(PgType::pgName)
            .collect(Collectors.joining(", "));

    public UnsupportedTypeException(int typeOid) {
        super("Tipo sem conversão suportada: OID " + typeOid + ". Suportados: " + SUPPORTED, typeOid, null);
    }
}