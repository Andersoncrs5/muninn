package muninn.core.lsn;

import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatNullPointerException;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class LsnTest {

    @Nested
    class ParsingAndFormatting {

        @ParameterizedTest
        @ValueSource(strings = {
                "0/0",
                "0/1",
                "0/16B3748",
                "16/B374D848",
                "FFFFFFFF/FFFFFFFF"
        })
        void parsesAndFormatsWithoutLosingValue(String text) {
            assertThat(Lsn.parse(text).toString()).isEqualTo(text);
        }

        @ParameterizedTest
        @CsvSource({
                "0/16b3748,        0/16B3748",
                "0/016B3748,       0/16B3748",
                "00000016/B374D848, 16/B374D848",
                "ffffffff/ffffffff, FFFFFFFF/FFFFFFFF"
        })
        void normalizesLowercaseAndLeadingZeros(String input, String expected) {
            assertThat(Lsn.parse(input).toString()).isEqualTo(expected);
        }

        @Test
        void combinesHighAndLowPartsIntoLong() {
            assertThat(Lsn.parse("16/B374D848").asLong())
                    .isEqualTo(0x16_B374D848L);
        }

        @ParameterizedTest
        @ValueSource(strings = {
                "",
                "16B3748",
                "1/2/3",
                "G/0",
                "0/G",
                "123456789/0",
                "0/123456789",
                " 0/1",
                "0/1 ",
                "-1/0",
                "/1",
                "1/"
        })
        void rejectsInvalidFormats(String text) {
            assertThatThrownBy(() -> Lsn.parse(text))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("Invalid LSN");
        }

        @Test
        void rejectsNullInput() {
            assertThatNullPointerException()
                    .isThrownBy(() -> Lsn.parse(null));
        }
    }

    @Nested
    class Comparison {

        @Test
        void comparesValuesAsUnsigned() {
            Lsn maximum = Lsn.parse("FFFFFFFF/FFFFFFFF");
            Lsn one = Lsn.parse("0/1");

            assertThat(maximum.asLong()).isNegative(); // Signed long can be misleading.
            assertThat(maximum).isGreaterThan(one);    // Unsigned comparison is correct.
            assertThat(maximum.isAfter(one)).isTrue();
            assertThat(one.isBefore(maximum)).isTrue();
        }

        @Test
        void comparesHighPartBeforeLowPart() {
            assertThat(Lsn.parse("1/0"))
                    .isGreaterThan(Lsn.parse("0/FFFFFFFF"));
        }

        @Test
        void sortsLsnsInCorrectOrder() {
            List<Lsn> lsns = new ArrayList<>(List.of(
                    Lsn.parse("FFFFFFFF/0"),
                    Lsn.parse("0/10"),
                    Lsn.parse("1/0"),
                    Lsn.INVALID,
                    Lsn.parse("0/FFFFFFFF")
            ));

            lsns.sort(null);

            assertThat(lsns)
                    .extracting(Lsn::toString)
                    .containsExactly(
                            "0/0",
                            "0/10",
                            "0/FFFFFFFF",
                            "1/0",
                            "FFFFFFFF/0"
                    );
        }

        @Test
        void comparesEqualityByValue() {
            assertThat(Lsn.parse("16/B374D848"))
                    .isEqualTo(Lsn.parse("16/b374d848"))
                    .hasSameHashCodeAs(Lsn.of(0x16_B374D848L));
        }
    }

    @Nested
    class Distance {

        @Test
        void calculatesBytesBetweenTwoLsns() {
            assertThat(
                    Lsn.parse("0/2000").bytesSince(Lsn.parse("0/1000"))
            ).isEqualTo(0x1000);
        }

        @Test
        void calculatesDistanceAcrossLowPartBoundary() {
            assertThat(
                    Lsn.parse("1/0").bytesSince(Lsn.parse("0/FFFFFFFF"))
            ).isEqualTo(1);
        }

        @Test
        void returnsZeroForSameLsn() {
            Lsn lsn = Lsn.parse("16/B374D848");

            assertThat(lsn.bytesSince(lsn)).isZero();
        }

        @Test
        void rejectsReversedOrder() {
            assertThatThrownBy(
                    () -> Lsn.parse("0/1000").bytesSince(Lsn.parse("0/2000"))
            )
                    .isInstanceOf(IllegalArgumentException.class);
        }
    }

    @Nested
    class Validity {

        @Test
        void zeroIsInvalid() {
            assertThat(Lsn.INVALID.isValid()).isFalse();
            assertThat(Lsn.parse("0/0")).isEqualTo(Lsn.INVALID);
        }

        @Test
        void anyNonZeroValueIsValid() {
            assertThat(Lsn.parse("0/1").isValid()).isTrue();
        }
    }
}