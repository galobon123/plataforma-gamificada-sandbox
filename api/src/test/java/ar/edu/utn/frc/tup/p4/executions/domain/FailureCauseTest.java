package ar.edu.utn.frc.tup.p4.executions.domain;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import static org.assertj.core.api.Assertions.assertThat;

class FailureCauseTest {

    @ParameterizedTest
    @CsvSource({
            "INVALID_GRADING_CONFIG, invalid_grading_config, false",
            "DOWNLOAD_FAILED, download_failed, true",
            "DOWNLOAD_REJECTED, download_rejected, false",
            "NOT_CLAIMED, not_claimed, true",
            "RUN_TIMED_OUT, run_timed_out, true"
    })
    void failureCausesHaveExpectedWireValuesAndRetryability(final FailureCause cause,
                                                            final String expectedWire,
                                                            final boolean expectedRetryable) {
        assertThat(cause.wireValue()).isEqualTo(expectedWire);
        assertThat(cause.isRetryable()).isEqualTo(expectedRetryable);
    }

    @Test
    void fromWireFindsKnownValues() {
        assertThat(FailureCause.fromWire("invalid_grading_config"))
                .contains(FailureCause.INVALID_GRADING_CONFIG);
        assertThat(FailureCause.fromWire("DOWNLOAD_FAILED"))
                .contains(FailureCause.DOWNLOAD_FAILED);
    }

    @Test
    void fromWireReturnsEmptyForUnknownOrBlank() {
        assertThat(FailureCause.fromWire(null)).isEmpty();
        assertThat(FailureCause.fromWire("")).isEmpty();
        assertThat(FailureCause.fromWire("unknown_cause")).isEmpty();
    }
}
