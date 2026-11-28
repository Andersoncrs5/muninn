package muninn.testkit.walsamples;

import muninn.core.lsn.Lsn;

import java.nio.ByteBuffer;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/** Um cenário capturado: metadados, o SQL que o produziu e as mensagens na ordem do stream. */
public record WalSample(Map<String, String> metadata, List<String> sql, List<Message> messages) {

    public WalSample {
        metadata = Collections.unmodifiableMap(new LinkedHashMap<>(metadata));
        sql = List.copyOf(sql);
        messages = List.copyOf(messages);
        if (!metadata.containsKey("scenario")) {
            throw new IllegalArgumentException("WAL sample sem metadado 'scenario'");
        }
    }

    public String scenario() {
        return metadata.get("scenario");
    }

    public List<Character> types() {
        return messages.stream().map(Message::type).toList();
    }

    /** Payload pgoutput como chegou, incluindo o byte de tipo, e o LSN do cabeçalho XLogData. */
    public record Message(Lsn walLsn, byte[] payload) {

        public Message {
            Objects.requireNonNull(walLsn, "walLsn");
            Objects.requireNonNull(payload, "payload");
            if (payload.length == 0) {
                throw new IllegalArgumentException("payload vazio");
            }
            payload = payload.clone();
        }

        public char type() {
            return (char) (payload[0] & 0xFF);
        }

        @Override
        public byte[] payload() {
            return payload.clone();
        }

        /** Somente leitura: quem decodifica não altera o sample. */
        public ByteBuffer buffer() {
            return ByteBuffer.wrap(payload).asReadOnlyBuffer();
        }
    }
}