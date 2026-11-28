package muninn.core.value;

import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Map;
import java.util.UUID;

import static java.util.Map.entry;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class PgTypesTest {

    private static ColumnValue v(PgType type, String raw) {
        return ColumnValue.text(raw, type.oid());
    }

    @Nested
    class Numeros {

        @Test
        void converteInteirosPorTamanho() {
            assertThat(PgTypes.asInt(v(PgType.INT2, "-32768"))).isEqualTo(-32_768);
            assertThat(PgTypes.asInt(v(PgType.INT4, "2147483647"))).isEqualTo(Integer.MAX_VALUE);
            assertThat(PgTypes.asLong(v(PgType.INT8, "9223372036854775807"))).isEqualTo(Long.MAX_VALUE);
            assertThat(PgTypes.asLong(v(PgType.INT4, "42"))).isEqualTo(42L);
        }

        @Test
        void numericPreservaAEscala() {
            assertThat(PgTypes.asBigDecimal(v(PgType.NUMERIC, "12.50")))
                    .isEqualTo(new BigDecimal("12.50"))
                    .extracting(BigDecimal::scale).isEqualTo(2);
        }

        @ParameterizedTest
        @ValueSource(strings = {"NaN", "Infinity", "-Infinity"})
        void numericEspecialNaoERepresentavel(String raw) {
            assertThatThrownBy(() -> PgTypes.asBigDecimal(v(PgType.NUMERIC, raw)))
                    .isInstanceOf(UnrepresentableValueException.class)
                    .hasMessageContaining("NaN nem infinito");
        }
    }

    @Nested
    class TextoEOutros {

        @Test
        void converteBooleanTextoJsonUuidEBytea() {
            assertThat(PgTypes.asBoolean(v(PgType.BOOL, "t"))).isTrue();
            assertThat(PgTypes.asBoolean(v(PgType.BOOL, "f"))).isFalse();
            assertThat(PgTypes.asString(v(PgType.TEXT, "Zoë Müller"))).isEqualTo("Zoë Müller");
            assertThat(PgTypes.asJson(v(PgType.JSONB, "{\"a\": 1}"))).isEqualTo("{\"a\": 1}");
            assertThat(PgTypes.asUuid(v(PgType.UUID, "a0eebc99-9c0b-4ef8-bb6d-6bb9bd380a11")))
                    .isEqualTo(UUID.fromString("a0eebc99-9c0b-4ef8-bb6d-6bb9bd380a11"));
            assertThat(PgTypes.asBytes(v(PgType.BYTEA, "\\xcafe00"))).containsExactly(0xCA, 0xFE, 0x00);
        }

        @Test
        void byteaEmFormatoEscapeIndicaSessaoNaoFixada() {
            assertThatThrownBy(() -> PgTypes.asBytes(v(PgType.BYTEA, "abc\\000")))
                    .isInstanceOf(UnrepresentableValueException.class)
                    .hasMessageContaining("bytea_output = hex");
        }
    }

    @Nested
    class Tempo {

        @Test
        void timestamptzEmUtcComESemFracao() {
            assertThat(PgTypes.asInstant(v(PgType.TIMESTAMPTZ, "2026-11-28 13:00:00+00")))
                    .isEqualTo(Instant.parse("2026-11-28T13:00:00Z"));
            assertThat(PgTypes.asInstant(v(PgType.TIMESTAMPTZ, "2026-11-28 13:00:00.123456+00")))
                    .isEqualTo(Instant.parse("2026-11-28T13:00:00.123456Z"));
        }

        @Test
        void timestamptzAceitaOutrosOffsets() {
            assertThat(PgTypes.asInstant(v(PgType.TIMESTAMPTZ, "2026-11-28 10:00:00-03")))
                    .isEqualTo(Instant.parse("2026-11-28T13:00:00Z"));
            assertThat(PgTypes.asInstant(v(PgType.TIMESTAMPTZ, "2026-11-28 18:30:00+05:30")))
                    .isEqualTo(Instant.parse("2026-11-28T13:00:00Z"));
        }

        @Test
        void anosComMaisDeQuatroDigitos() {
            assertThat(PgTypes.asInstant(v(PgType.TIMESTAMPTZ, "10000-01-01 00:00:00+00")))
                    .isEqualTo(Instant.parse("+10000-01-01T00:00:00Z"));
        }

        @Test
        void timestampEDate() {
            assertThat(PgTypes.asLocalDateTime(v(PgType.TIMESTAMP, "2026-11-28 13:00:00.5")))
                    .isEqualTo(LocalDateTime.of(2026, 11, 28, 13, 0, 0, 500_000_000));
            assertThat(PgTypes.asLocalDate(v(PgType.DATE, "2026-11-28")))
                    .isEqualTo(LocalDate.of(2026, 11, 28));
        }

        @ParameterizedTest
        @ValueSource(strings = {"infinity", "-infinity", "0044-03-15 BC"})
        void infinitoEDatasBcNaoSaoRepresentaveis(String raw) {
            assertThatThrownBy(() -> PgTypes.asLocalDate(v(PgType.DATE, raw)))
                    .isInstanceOf(UnrepresentableValueException.class);
        }

        @Test
        void dataInexistenteNaoEAjustadaEmSilencio() {
            assertThatThrownBy(() -> PgTypes.asLocalDate(v(PgType.DATE, "2026-02-30")))
                    .isInstanceOf(UnrepresentableValueException.class)
                    .hasMessageContaining("fora do formato");
        }
    }

    @Nested
    class NuloToastETipos {

        @Test
        void nullViraNullEmTodaConversao() {
            assertThat(PgTypes.asLong(ColumnValue.NULL)).isNull();
            assertThat(PgTypes.asInstant(ColumnValue.NULL)).isNull();
            assertThat(PgTypes.toJava(ColumnValue.NULL)).isNull();
        }

        @Test
        void converterToastNaoAlteradoEErroDeProgramacao() {
            assertThatThrownBy(() -> PgTypes.asString(ColumnValue.UNCHANGED_TOAST))
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("trate UnchangedToast");
        }

        @Test
        void oidForaDoConjuntoEUnsupportedType() {
            int inet = 869;
            assertThatThrownBy(() -> PgTypes.toJava(ColumnValue.text("10.0.0.1", inet)))
                    .isInstanceOf(UnsupportedTypeException.class)
                    .isInstanceOf(DataConversionException.class)
                    .hasMessageContaining("OID 869");
        }

        @Test
        void tipoIncompativelEErroDeProgramacaoNaoDeDado() {
            assertThatThrownBy(() -> PgTypes.asLong(v(PgType.TEXT, "42")))
                    .isInstanceOf(IllegalArgumentException.class)
                    .isNotInstanceOf(DataConversionException.class)
                    .hasMessageContaining("text não converte para Long");
        }
    }

    /** Um tipo novo no enum sem exemplo aqui faz este teste falhar. */
    private static final Map<PgType, String> SAMPLES = Map.ofEntries(
            entry(PgType.BOOL, "t"),
            entry(PgType.BYTEA, "\\x0a0b"),
            entry(PgType.INT2, "1"),
            entry(PgType.INT4, "1"),
            entry(PgType.INT8, "1"),
            entry(PgType.TEXT, "x"),
            entry(PgType.VARCHAR, "x"),
            entry(PgType.DATE, "2026-11-28"),
            entry(PgType.TIMESTAMP, "2026-11-28 13:00:00"),
            entry(PgType.TIMESTAMPTZ, "2026-11-28 13:00:00+00"),
            entry(PgType.NUMERIC, "1.5"),
            entry(PgType.UUID, "a0eebc99-9c0b-4ef8-bb6d-6bb9bd380a11"),
            entry(PgType.JSONB, "{}"));

    @ParameterizedTest
    @EnumSource(PgType.class)
    void todoTipoSuportadoTemExemploEConverte(PgType type) {
        assertThat(SAMPLES).containsKey(type);
        assertThat(PgTypes.toJava(v(type, SAMPLES.get(type)))).isNotNull();
    }
}