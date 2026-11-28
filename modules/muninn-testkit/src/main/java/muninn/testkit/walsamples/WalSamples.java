package muninn.testkit.walsamples;

import muninn.core.lsn.Lsn;
import muninn.testkit.walsamples.WalSample.Message;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Lê e escreve o formato .walsample (ADR 0010):
 * <pre>
 * # scenario: insert-single
 * # sql: INSERT INTO ...
 * 0/199C1B0    B 0000000001...
 * 0/0          R 0000401473...
 * </pre>
 */
public final class WalSamples {

    public static final String PG16 = "pg16";
    public static final String INDEX = "index.txt";

    private static final String ROOT = "/wal-samples/";
    private static final String EXTENSION = ".walsample";
    private static final HexFormat HEX = HexFormat.of();

    private WalSamples() {
    }

    public static WalSample load(String scenario) {
        return load(PG16, scenario);
    }

    public static WalSample load(String version, String scenario) {
        return parse(readResource(version, scenario + EXTENSION));
    }

    /** Cenários listados no index.txt gravado pela captura. */
    public static List<String> scenarios(String version) {
        return readResource(version, INDEX).stream()
                .map(String::strip)
                .filter(line -> !line.isEmpty() && !line.startsWith("#"))
                .toList();
    }

    public static WalSample parse(List<String> lines) {
        Map<String, String> metadata = new LinkedHashMap<>();
        List<String> sql = new ArrayList<>();
        List<Message> messages = new ArrayList<>();

        for (int i = 0; i < lines.size(); i++) {
            String line = lines.get(i).strip();
            if (line.isEmpty()) {
                continue;
            }
            if (line.startsWith("#")) {
                parseHeader(line.substring(1).strip(), metadata, sql);
            } else {
                messages.add(parseMessage(line, i + 1));
            }
        }
        return new WalSample(metadata, sql, messages);
    }

    public static List<String> format(WalSample sample) {
        List<String> lines = new ArrayList<>();
        sample.metadata().forEach((key, value) -> lines.add("# " + key + ": " + singleLine(value)));
        sample.sql().forEach(statement -> lines.add("# sql: " + singleLine(statement)));
        for (Message message : sample.messages()) {
            lines.add(String.format("%-12s %c %s",
                    message.walLsn(), message.type(), HEX.formatHex(message.payload())));
        }
        return lines;
    }

    /** Grava um arquivo por cenário e o index.txt. Sobrescreve. */
    public static void write(Path directory, List<WalSample> samples) throws IOException {
        Files.createDirectories(directory);
        List<String> index = new ArrayList<>();
        index.add("# Gerado por WalSampleCaptureIT. Não editar à mão.");
        for (WalSample sample : samples) {
            Files.write(directory.resolve(sample.scenario() + EXTENSION), format(sample), StandardCharsets.UTF_8);
            index.add(sample.scenario());
        }
        Files.write(directory.resolve(INDEX), index, StandardCharsets.UTF_8);
    }

    // ---------------------------------------------------------------- internos

    private static void parseHeader(String header, Map<String, String> metadata, List<String> sql) {
        int colon = header.indexOf(':');
        if (colon < 0) {
            return; // comentário livre
        }
        String key = header.substring(0, colon).strip();
        String value = header.substring(colon + 1).strip();
        if (key.equals("sql")) {
            sql.add(value);
        } else {
            metadata.put(key, value);
        }
    }

    private static Message parseMessage(String line, int number) {
        String[] parts = line.split("\\s+");
        if (parts.length != 3 || parts[1].length() != 1) {
            throw new IllegalArgumentException("Linha " + number + ": esperado 'LSN TIPO HEX', recebido: "
                    + (line.length() > 60 ? line.substring(0, 60) + "..." : line));
        }
        Message message;
        try {
            message = new Message(Lsn.parse(parts[0]), HEX.parseHex(parts[2]));
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("Linha " + number + ": " + e.getMessage(), e);
        }
        if (message.type() != parts[1].charAt(0)) {
            throw new IllegalArgumentException("Linha " + number + ": tipo declarado '" + parts[1]
                    + "' difere do primeiro byte do payload '" + message.type() + "'");
        }
        return message;
    }

    private static List<String> readResource(String version, String file) {
        String path = ROOT + version + "/" + file;
        try (InputStream in = WalSamples.class.getResourceAsStream(path)) {
            if (in == null) {
                throw new IllegalArgumentException("Não encontrado no classpath: " + path
                        + ". Rode a captura (WalSampleCaptureIT com -Dmuninn.walsamples.capture=true).");
            }
            return new String(in.readAllBytes(), StandardCharsets.UTF_8).lines().toList();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static String singleLine(String value) {
        if (value.contains("\n") || value.contains("\r")) {
            throw new IllegalArgumentException("Valor com quebra de linha não cabe no formato: " + value);
        }
        return value;
    }
}