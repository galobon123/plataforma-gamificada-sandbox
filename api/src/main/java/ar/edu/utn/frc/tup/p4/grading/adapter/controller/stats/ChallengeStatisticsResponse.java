package ar.edu.utn.frc.tup.p4.grading.adapter.controller.stats;

import ar.edu.utn.frc.tup.p4.grading.domain.stats.ChallengeStatistics;
import com.fasterxml.jackson.annotation.JsonProperty;
import io.swagger.v3.oas.annotations.media.Schema;
import java.math.BigDecimal;
import java.util.List;
import java.util.Objects;

/**
 * Wire response for {@code GET /api/sandbox/grading/challenges/statistics}.
 *
 * @param testsRepo repository of tests
 * @param testsPath relative path to tests
 * @param totalSubmissions total non-dry-run submissions of the challenge, graded or not
 * @param completedSubmissions real submissions that finished with state COMPLETED
 * @param gradedSubmissions submissions that finished grading with a score
 * @param approvedSubmissions deprecated count derived from the technical score threshold
 * @param approvalRate deprecated ratio derived from approved and graded submissions
 * @param averageScore average technical score earned across graded submissions, not a grade
 * @param resultsScanned stored results read to rank the most-failed tests
 * @param resultsWindow maximum results read; the ranking covers only the newest submissions when reached
 * @param mostFailedTests ranked list of most-failed tests within the scanned results
 */
@SuppressWarnings("PMD.UnusedAssignment")
public record ChallengeStatisticsResponse(
        @JsonProperty("tests_repo") String testsRepo,
        @JsonProperty("tests_path") String testsPath,
        @JsonProperty("total_submissions") long totalSubmissions,
        @Schema(
                description = "Cantidad de entregas reales cuyo job terminó en estado COMPLETED; "
                        + "es un conteo técnico, no un veredicto.")
        @JsonProperty("completed_submissions") long completedSubmissions,
        @JsonProperty("graded_submissions") long gradedSubmissions,
        @Schema(
                deprecated = true,
                description = "Obsoleto: el Sandbox no decide la aprobación, la decide el Motor; "
                        + "se mantiene por compatibilidad y se retirará cuando se confirme que ningún servicio lo usa.")
        @JsonProperty("approved_submissions") long approvedSubmissions,
        @Schema(
                deprecated = true,
                description = "Obsoleto: el Sandbox no decide la aprobación, la decide el Motor; "
                        + "se mantiene por compatibilidad y se retirará cuando se confirme que ningún servicio lo usa.")
        @JsonProperty("approval_rate") BigDecimal approvalRate,
        @Schema(description = "Promedio del puntaje técnico obtenido en las entregas calificadas; no es una nota.")
        @JsonProperty("average_score") BigDecimal averageScore,
        @JsonProperty("results_scanned") long resultsScanned,
        @JsonProperty("results_window") long resultsWindow,
        @JsonProperty("most_failed_tests") List<FailedTestResponse> mostFailedTests
) {

    /**
     * Compact constructor validating non-null identity fields and copying test list.
     */
    public ChallengeStatisticsResponse {
        Objects.requireNonNull(testsRepo, "testsRepo must not be null");
        Objects.requireNonNull(testsPath, "testsPath must not be null");
        mostFailedTests = mostFailedTests != null ? List.copyOf(mostFailedTests) : List.of();
    }

    /**
     * Maps domain statistics to wire response.
     *
     * @param domain domain challenge statistics
     * @return equivalent wire response
     */
    public static ChallengeStatisticsResponse from(final ChallengeStatistics domain) {
        Objects.requireNonNull(domain, "domain must not be null");
        final List<FailedTestResponse> failedTests = domain.mostFailedTests().stream()
                .map(t -> new FailedTestResponse(t.className(), t.methodName(), t.suite(), t.failureCount()))
                .toList();
        return new ChallengeStatisticsResponse(
                domain.testsRepo(),
                domain.testsPath(),
                domain.totalSubmissions(),
                domain.completedSubmissions(),
                domain.gradedSubmissions(),
                domain.approvedSubmissions(),
                domain.approvalRate(),
                domain.averageScore(),
                domain.resultsScanned(),
                domain.resultsWindow(),
                failedTests
        );
    }
}
