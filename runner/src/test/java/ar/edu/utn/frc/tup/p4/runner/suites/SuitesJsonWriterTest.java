package ar.edu.utn.frc.tup.p4.runner.suites;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** The writer and {@link SuitesJson#parse} are two halves of one contract: what one writes the other accepts. */
class SuitesJsonWriterTest {

    private static final SuitesSpec TWO_SUITES = new SuitesSpec(List.of(
            new SuiteSpec("basicos", List.of("ej4.BasicTest"), List.of("suma"), Duration.ofSeconds(120)),
            new SuiteSpec("avanzados", List.of("ej4.A", "ej4.B"), List.of(), Duration.ofSeconds(30))));

    @Test
    void writesTheExactDocumentOfTheFormat() {
        String json = new String(SuitesJsonWriter.render(TWO_SUITES), StandardCharsets.UTF_8);

        assertThat(json).isEqualTo("{\"schema\":\"sandbox.runner.suites/v1\",\"suites\":["
                + "{\"id\":\"basicos\",\"classes\":[\"ej4.BasicTest\"],\"methods\":[\"suma\"],"
                + "\"timeout_seconds\":120},"
                + "{\"id\":\"avanzados\",\"classes\":[\"ej4.A\",\"ej4.B\"],\"methods\":[],"
                + "\"timeout_seconds\":30}]}");
    }

    @Test
    void whatIsWrittenIsParsedBackToAnEqualModel() throws Exception {
        SuitesSpec parsed = SuitesJson.parse(SuitesJsonWriter.render(TWO_SUITES));

        assertThat(parsed).isEqualTo(TWO_SUITES);
    }

    @Test
    void escapesTextInsteadOfConcatenatingIt() throws Exception {
        SuitesSpec spec = new SuitesSpec(List.of(
                new SuiteSpec("a.b-c_d", List.of("p.Árbol"), List.of(), Duration.ofSeconds(1))));

        assertThat(SuitesJson.parse(SuitesJsonWriter.render(spec))).isEqualTo(spec);
    }

    @Test
    void roundTripsNonAsciiIdentifiersOutsideTheBasicPlane() throws Exception {
        SuitesSpec spec = new SuitesSpec(List.of(new SuiteSpec("s", List.of("p.$x𝒜"),
                List.of(), Duration.ofSeconds(1))));

        assertThat(SuitesJson.parse(SuitesJsonWriter.render(spec))).isEqualTo(spec);
    }

    @ParameterizedTest
    @ValueSource(longs = {500, 1500})
    void refusesATimeoutThatIsNotWholeSeconds(long millis) {
        SuitesSpec spec = new SuitesSpec(List.of(new SuiteSpec("s", List.of("p.T"), List.of(),
                Duration.ofMillis(millis))));

        assertThatThrownBy(() -> SuitesJsonWriter.render(spec))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("whole");
    }
}
