package muninn.testkit.walsamples;

import muninn.core.lsn.Lsn;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class WalSamplesTest {

    private static final List<String> SAMPLE = List.of(
            "# scenario: exemplo",
            "# postgres: 16.4",
            "# comentário livre sem dois-pontos é ignorado",
            "# sql: BEGIN",
            "# sql: INSERT INTO t VALUES (1)",
            "",
            "0/199C1B0    B 42000000000199c1b0",
            "0/0          R 52deadbeef");

    @Test
    void parseLeMetadadosSqlEMensagens() {
        WalSample sample = WalSamples.parse(SAMPLE);

        assertThat(sample.scenario()).isEqualTo("exemplo");
        assertThat(sample.metadata()).containsEntry("postgres", "16.4");
        assertThat(sample.sql()).containsExactly("BEGIN", "INSERT INTO t VALUES (1)");
        assertThat(sample.types()).containsExactly('B', 'R');
        assertThat(sample.messages().get(1).walLsn()).isEqualTo(Lsn.INVALID);
    }

    @Test
    void formatEParseFazemIdaEVolta() {
        WalSample original = WalSamples.parse(SAMPLE);

        WalSample again = WalSamples.parse(WalSamples.format(original));

        assertThat(again.metadata()).isEqualTo(original.metadata());
        assertThat(again.sql()).isEqualTo(original.sql());
        assertThat(again.messages()).hasSameSizeAs(original.messages());
        for (int i = 0; i < original.messages().size(); i++) {
            assertThat(again.messages().get(i).payload()).isEqualTo(original.messages().get(i).payload());
            assertThat(again.messages().get(i).walLsn()).isEqualTo(original.messages().get(i).walLsn());
        }
    }

    @Test
    void tipoDeclaradoPrecisaBaterComOPayload() {
        assertThatThrownBy(() -> WalSamples.parse(List.of("# scenario: x", "0/1 C 42")))
                .hasMessageContaining("Linha 2")
                .hasMessageContaining("tipo declarado 'C' difere do primeiro byte do payload 'B'");
    }

    @Test
    void linhaForaDoFormato() {
        assertThatThrownBy(() -> WalSamples.parse(List.of("# scenario: x", "0/1 B")))
                .hasMessageContaining("esperado 'LSN TIPO HEX'");
    }

    @Test
    void exigeCenario() {
        assertThatThrownBy(() -> WalSamples.parse(List.of("0/1 B 42")))
                .hasMessageContaining("sem metadado 'scenario'");
    }

    @Test
    void bufferEhSomenteLeituraEPayloadEhCopia() {
        WalSample.Message message = WalSamples.parse(SAMPLE).messages().getFirst();

        assertThat(message.buffer().isReadOnly()).isTrue();
        message.payload()[0] = 0;
        assertThat(message.type()).isEqualTo('B');
    }
}