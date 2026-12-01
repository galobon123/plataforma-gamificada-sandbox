package ar.edu.utn.frc.tup.p4.grading.domain.composition;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class CompositionResultValidatorTest {

    private static final CompositionPlan PLAN = CompositionPlan.of(
            List.of("api-a", "api-b", "web-ui"), List.of("api-a", "web-ui"),
            new LinkedHashMap<>(Map.of("a-basic", "api-a", "ui-smoke", "web-ui")));

    private static ResultRejection reject(final Integer version, final ReportedSuite... suites) {
        return CompositionResultValidator.validate(PLAN, version, List.of(suites)).rejection();
    }

    @Test
    @DisplayName("A v2 report that matches the plan is accepted")
    void matchingReportIsAccepted() {
        final ResultCheck check = CompositionResultValidator.validate(PLAN, 2,
                List.of(new ReportedSuite("ui-smoke", "web-ui"), new ReportedSuite("a-basic", "api-a")));

        assertThat(check.accepted()).isTrue();
        assertThat(check.rejection()).isNull();
    }

    @Test
    @DisplayName("A report without a supported version marker (2 or 3) is rejected, never scored as a v1 partial result")
    void missingOrOldVersionIsRejected() {
        final ReportedSuite a = new ReportedSuite("a-basic", "api-a");
        final ReportedSuite u = new ReportedSuite("ui-smoke", "web-ui");

        assertThat(reject(null, a, u)).isEqualTo(ResultRejection.UNSUPPORTED_RESULT_VERSION);
        assertThat(reject(1, a, u)).isEqualTo(ResultRejection.UNSUPPORTED_RESULT_VERSION);
        assertThat(reject(4, a, u)).isEqualTo(ResultRejection.UNSUPPORTED_RESULT_VERSION);
    }

    @Test
    @DisplayName("Missing, extra, duplicated or mis-correlated suites are rejected")
    void correlationMismatchesAreRejected() {
        final ReportedSuite a = new ReportedSuite("a-basic", "api-a");
        final ReportedSuite u = new ReportedSuite("ui-smoke", "web-ui");

        assertThat(reject(2, a)).isEqualTo(ResultRejection.SUITE_MISSING);
        assertThat(reject(2, a, u, new ReportedSuite("rogue", "api-b")))
                .isEqualTo(ResultRejection.SUITE_UNEXPECTED);
        assertThat(reject(2, a, a, u)).isEqualTo(ResultRejection.SUITE_DUPLICATED);
        assertThat(reject(2, new ReportedSuite("a-basic", "web-ui"), u))
                .isEqualTo(ResultRejection.COMPONENT_MISMATCH);
        assertThat(reject(2, new ReportedSuite("a-basic", null), u))
                .isEqualTo(ResultRejection.COMPONENT_MISMATCH);
    }

    @Test
    @DisplayName("After a failed compilation the absent suites are accepted, but reported ones stay checked")
    void compilationFailureDoesNotRequireSuites() {
        assertThat(CompositionResultValidator.validate(PLAN, 2, List.of(), true).accepted()).isTrue();
        assertThat(CompositionResultValidator.validate(PLAN, 2, List.of(), false).rejection())
                .isEqualTo(ResultRejection.SUITE_MISSING);
        assertThat(CompositionResultValidator.validate(PLAN, 2, List.of(new ReportedSuite("rogue", "api-b")), true)
                .rejection()).isEqualTo(ResultRejection.SUITE_UNEXPECTED);
        assertThat(CompositionResultValidator.validate(PLAN, null, List.of(), true).rejection())
                .isEqualTo(ResultRejection.UNSUPPORTED_RESULT_VERSION);
    }

    @Test
    @DisplayName("No rejection is ever attributed to the student")
    void rejectionsAreNeverStudentFault() {
        for (final ResultRejection rejection : ResultRejection.values()) {
            assertThat(rejection.studentFault()).as(rejection.name()).isFalse();
        }
    }

    @Test
    @DisplayName("Version 3 with all suites present is accepted identically to version 2")
    void versionThreeWithAllSuitesAccepted() {
        final List<ReportedSuite> reported = List.of(
                new ReportedSuite("ui-smoke", "web-ui"),
                new ReportedSuite("a-basic", "api-a"));
        assertThat(CompositionResultValidator.validate(PLAN, 3, reported, Set.of()).accepted()).isTrue();
    }

    @Test
    @DisplayName("Version 3 missing suite is accepted if its component is excused, rejected if not excused")
    void versionThreeExcusesSuitesPerComponent() {
        // Missing a-basic (owned by api-a), but ui-smoke (owned by web-ui) is reported
        final List<ReportedSuite> onlyWebUi = List.of(new ReportedSuite("ui-smoke", "web-ui"));

        // api-a is in componentsWithoutSuites -> accepted
        assertThat(CompositionResultValidator.validate(PLAN, 3, onlyWebUi, Set.of("api-a")).accepted()).isTrue();

        // api-a is NOT excused -> SUITE_MISSING
        assertThat(CompositionResultValidator.validate(PLAN, 3, onlyWebUi, Set.of("other-component")).rejection())
                .isEqualTo(ResultRejection.SUITE_MISSING);
        assertThat(CompositionResultValidator.validate(PLAN, 3, onlyWebUi, Set.of()).rejection())
                .isEqualTo(ResultRejection.SUITE_MISSING);
    }

    @Test
    @DisplayName("Null plan or report fail fast")
    void nullInputs() {
        assertThatThrownBy(() -> CompositionResultValidator.validate(null, 2, List.of()))
                .isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> CompositionResultValidator.validate(PLAN, 2, null))
                .isInstanceOf(NullPointerException.class);
    }
}
