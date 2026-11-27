package muninn.core.pipeline;

import java.time.Duration;
import java.util.Objects;
import java.util.regex.Pattern;


public record SourceConnection(
        String host,
        int port,
        String database,
        String user,
        String password,
        String slotName,
        String publication,
        Duration statusInterval
) {

    private static final Pattern SLOT_NAME = Pattern.compile("^[a-z0-9_]{1,63}$");

    public SourceConnection {
        Objects.requireNonNull(host, "host");
        Objects.requireNonNull(database, "database");
        Objects.requireNonNull(user, "user");
        Objects.requireNonNull(password, "password");
        Objects.requireNonNull(slotName, "slotName");
        Objects.requireNonNull(publication, "publication");
        Objects.requireNonNull(statusInterval, "statusInterval");

        if (port < 1 || port > 65_535) {
            throw new IllegalArgumentException("porta inválida: " + port);
        }

        if (!SLOT_NAME.matcher(slotName).matches()) {
            throw new IllegalArgumentException(
                    "nome de slot inválido: '" + slotName + "' (use [a-z0-9_], até 63 caracteres)");
        }
        if (statusInterval.isNegative() || statusInterval.isZero()) {
            throw new IllegalArgumentException("statusInterval deve ser positivo: " + statusInterval);
        }
    }

    public String jdbcUrl() {
        return "jdbc:postgresql://%s:%d/%s".formatted(host, port, database);
    }

    @Override
    public String toString() {
        return "SourceConnection[host=%s, port=%d, database=%s, user=%s, slot=%s, publication=%s, statusInterval=%s]"
                .formatted(host, port, database, user, slotName, publication, statusInterval);
    }
}