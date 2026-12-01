package ar.edu.utn.frc.tup.p4.agent.analysis;

import ar.edu.utn.frc.tup.p4.agent.result.CauseCode;

/**
 * Maps the error codes of the analysis image (images/java21-pmd/README.md) to the stable failure of the agent. A failure
 * is never a grade. The cause text carries the image code, never the image's free text.
 */
final class ImageErrors {

    private ImageErrors() {
    }

    /**
     * The failure for an image error code.
     *
     * @param imageError the {@code error} field of a valid error summary
     * @return the failure; an unknown code is invalid and not retried
     */
    static AnalysisFailure failure(String imageError) {
        String cause = "analysis tool error: " + imageError;
        return switch (imageError) {
            // The same delivery fails the same way: retrying only burns time.
            case "invalid_arguments", "no_java_sources", "unsupported_file_name", "pmd_processing_errors",
                    "pmd_out_of_memory", "pmd_killed" -> new AnalysisFailure(CauseCode.RUNNER_FAILED, cause, false);
            // Slow or contended host: another attempt can succeed.
            case "pmd_timeout" -> new AnalysisFailure(CauseCode.WALL_CLOCK_EXCEEDED, cause, true);
            // Unexplained PMD crash: one more attempt is reasonable.
            case "pmd_failed" -> new AnalysisFailure(CauseCode.RUNNER_FAILED, cause, true);
            default -> new AnalysisFailure(CauseCode.RESULTS_INVALID, "analysis tool reported an unknown error code", false);
        };
    }
}
