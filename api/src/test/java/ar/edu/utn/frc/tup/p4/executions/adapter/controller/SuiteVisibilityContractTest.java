package ar.edu.utn.frc.tup.p4.executions.adapter.controller;

import ar.edu.utn.frc.tup.p4.grading.domain.config.SuiteVisibility;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.Set;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Contract test ensuring visibility wire names stay aligned between the
 * {@code grading} domain enum and the {@code executions} adapter index.
 */
class SuiteVisibilityContractTest {

    @Test
    @DisplayName("SuiteVisibilityIndex allowed visibilities match SuiteVisibility domain values")
    void allowedVisibilitiesMatchDomainValues() {
        final Set<String> domainValues = Arrays.stream(SuiteVisibility.values())
                .map(SuiteVisibility::getValue)
                .collect(Collectors.toSet());

        assertThat(SuiteVisibilityIndex.ALLOWED_VISIBILITIES).isEqualTo(domainValues);
    }

    @Test
    @DisplayName("SuiteVisibilityIndex default visibility matches domain TESTS default")
    void defaultVisibilityMatchesDomainDefault() {
        assertThat(SuiteVisibilityIndex.DEFAULT_VISIBILITY)
                .isEqualTo(SuiteVisibility.TESTS.getValue());
    }
}
