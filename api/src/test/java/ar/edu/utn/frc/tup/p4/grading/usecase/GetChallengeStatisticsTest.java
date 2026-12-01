package ar.edu.utn.frc.tup.p4.grading.usecase;

import java.util.UUID;
import ar.edu.utn.frc.tup.p4.grading.domain.port.ChallengeStatisticsProvider;
import ar.edu.utn.frc.tup.p4.grading.domain.stats.ChallengeStatistics;
import ar.edu.utn.frc.tup.p4.grading.domain.stats.FailedTestStatistic;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.math.BigDecimal;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class GetChallengeStatisticsTest {

    private static final UUID ORGANIZATION_ID = UUID.fromString("22222222-2222-4222-8222-222222222222");

    private ChallengeStatisticsProvider provider;
    private GetChallengeStatistics useCase;

    @BeforeEach
    void setUp() {
        provider = mock(ChallengeStatisticsProvider.class);
        useCase = new GetChallengeStatistics(provider);
    }

    @Test
    @DisplayName("Constructor rejects null provider")
    void constructorRejectsNullProvider() {
        assertThatThrownBy(() -> new GetChallengeStatistics(null))
                .isInstanceOf(NullPointerException.class)
                .hasMessageContaining("statisticsProvider");
    }

    @Test
    @DisplayName("Average case: passes custom threshold and limit to provider")
    void averageCaseDelegatesToProvider() {
        final ChallengeStatistics expected = new ChallengeStatistics(
                "org/repo",
                "tp1/grading.yml",
                10,
                10,
                10,
                8,
                new BigDecimal("0.8000"),
                new BigDecimal("85.50"),
                10,
                1000,
                List.of(new FailedTestStatistic("com.Test", "m1", "suite1", 2))
        );

        when(provider.getStatistics("org/repo", "tp1/grading.yml", new BigDecimal("70.0"), 5, ORGANIZATION_ID))
                .thenReturn(expected);

        final ChallengeStatistics result = useCase.execute("org/repo", "tp1/grading.yml", new BigDecimal("70.0"), 5,
                ORGANIZATION_ID);

        assertThat(result).isSameAs(expected);
        verify(provider).getStatistics("org/repo", "tp1/grading.yml", new BigDecimal("70.0"), 5, ORGANIZATION_ID);
    }

    @Test
    @DisplayName("Normalizes the tests repository to lower case before asking the provider")
    void normalizesTestsRepoToLowerCase() {
        final ChallengeStatistics expected = new ChallengeStatistics(
                "org/repo", "tp1/grading.yml", 0, 0, 0, 0, null, null, 0, 1000, List.of());
        when(provider.getStatistics("org/repo", "tp1/grading.yml", new BigDecimal("60.0"), 10, ORGANIZATION_ID))
                .thenReturn(expected);

        final ChallengeStatistics result = useCase.execute("ORG/Repo", "tp1/grading.yml", null, null, ORGANIZATION_ID);

        assertThat(result).isSameAs(expected);
    }

    @Test
    @DisplayName("Edge case: applies default threshold 60.0 and limit 10 when nulls are supplied")
    void appliesDefaultsWhenNullsSupplied() {
        final ChallengeStatistics expected = new ChallengeStatistics(
                "org/repo", "tp1/grading.yml", 0, 0, 0, 0, null, null, 0, 1000, List.of());
        when(provider.getStatistics(eq("org/repo"), eq("tp1/grading.yml"), eq(GetChallengeStatistics.DEFAULT_PASS_THRESHOLD), eq(GetChallengeStatistics.DEFAULT_MAX_FAILED_TESTS),
                eq(ORGANIZATION_ID)))
                .thenReturn(expected);

        final ChallengeStatistics result = useCase.execute("org/repo", "tp1/grading.yml", null, null, ORGANIZATION_ID);

        assertThat(result).isSameAs(expected);
        verify(provider).getStatistics("org/repo", "tp1/grading.yml", new BigDecimal("60.0"), 10, ORGANIZATION_ID);
    }

    @Test
    @DisplayName("Edge case: clamps limit to 100 if requested limit exceeds 100")
    void clampsLimitToMaximum() {
        final ChallengeStatistics expected = new ChallengeStatistics(
                "org/repo", "tp1/grading.yml", 0, 0, 0, 0, null, null, 0, 1000, List.of());
        when(provider.getStatistics(any(), any(), any(), eq(100), eq(ORGANIZATION_ID)))
                .thenReturn(expected);

        final ChallengeStatistics result = useCase.execute("org/repo", "tp1/grading.yml", new BigDecimal("50.0"), 250,
                ORGANIZATION_ID);

        assertThat(result).isSameAs(expected);
        verify(provider).getStatistics("org/repo", "tp1/grading.yml", new BigDecimal("50.0"), 100, ORGANIZATION_ID);
    }

    @Test
    @DisplayName("Edge case: defaults limit to 10 if non-positive limit supplied")
    void defaultsLimitWhenNonPositive() {
        final ChallengeStatistics expected = new ChallengeStatistics(
                "org/repo", "tp1/grading.yml", 0, 0, 0, 0, null, null, 0, 1000, List.of());
        when(provider.getStatistics(any(), any(), any(), eq(10), eq(ORGANIZATION_ID)))
                .thenReturn(expected);

        useCase.execute("org/repo", "tp1/grading.yml", new BigDecimal("60.0"), 0, ORGANIZATION_ID);
        useCase.execute("org/repo", "tp1/grading.yml", new BigDecimal("60.0"), -5, ORGANIZATION_ID);

        verify(provider, org.mockito.Mockito.times(2))
                .getStatistics("org/repo", "tp1/grading.yml", new BigDecimal("60.0"), 10, ORGANIZATION_ID);
    }

    @ParameterizedTest
    @ValueSource(strings = {"0.0", "100.0", "50.5"})
    @DisplayName("Edge case: accepts boundary threshold values 0.0 and 100.0")
    void acceptsBoundaryThresholds(final String thresholdStr) {
        final BigDecimal threshold = new BigDecimal(thresholdStr);
        final ChallengeStatistics expected = new ChallengeStatistics(
                "org/repo", "tp1/grading.yml", 0, 0, 0, 0, null, null, 0, 1000, List.of());
        when(provider.getStatistics(eq("org/repo"), eq("tp1/grading.yml"), eq(threshold), anyInt(),
                eq(ORGANIZATION_ID)))
                .thenReturn(expected);

        final ChallengeStatistics result = useCase.execute("org/repo", "tp1/grading.yml", threshold, 10,
                ORGANIZATION_ID);

        assertThat(result).isSameAs(expected);
    }

    @Test
    @DisplayName("Error case: rejects null testsRepo")
    void rejectsNullRepo() {
        assertThatThrownBy(() -> useCase.execute(null, "tp1/grading.yml", null, null, ORGANIZATION_ID))
                .isInstanceOf(NullPointerException.class)
                .hasMessageContaining("testsRepo");
    }

    @Test
    @DisplayName("Error case: rejects null testsPath")
    void rejectsNullPath() {
        assertThatThrownBy(() -> useCase.execute("org/repo", null, null, null, ORGANIZATION_ID))
                .isInstanceOf(NullPointerException.class)
                .hasMessageContaining("testsPath");
    }

    @Test
    @DisplayName("Error case: rejects negative threshold")
    void rejectsNegativeThreshold() {
        assertThatThrownBy(() -> useCase.execute("org/repo", "tp1/grading.yml", new BigDecimal("-0.1"), 10,
                ORGANIZATION_ID))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("passThreshold must be between 0.0 and 100.0");
    }

    @Test
    @DisplayName("Error case: rejects threshold greater than 100.0")
    void rejectsThresholdGreaterThan100() {
        assertThatThrownBy(() -> useCase.execute("org/repo", "tp1/grading.yml", new BigDecimal("100.1"), 10,
                ORGANIZATION_ID))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("passThreshold must be between 0.0 and 100.0");
    }
}
