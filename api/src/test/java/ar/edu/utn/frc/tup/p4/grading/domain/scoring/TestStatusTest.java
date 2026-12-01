package ar.edu.utn.frc.tup.p4.grading.domain.scoring;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Unit tests for {@link TestStatus} (issue #565).
 */
class TestStatusTest {

    @ParameterizedTest
    @EnumSource(value = TestStatus.class, names = {"FAILED", "ERROR"})
    void failedAndErrorAreFailures(final TestStatus status) {
        assertThat(status.isFailure()).isTrue();
    }

    @ParameterizedTest
    @EnumSource(value = TestStatus.class, names = {"PASSED", "SKIPPED", "NOT_RUN"})
    void passedSkippedAndNotRunAreNotFailures(final TestStatus status) {
        assertThat(status.isFailure()).isFalse();
    }
}
