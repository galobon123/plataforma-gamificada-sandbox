package ar.edu.utn.frc.tup.p4.grading.adapter;

import ar.edu.utn.frc.tup.p4.grading.domain.composition.ComponentReadiness;
import ar.edu.utn.frc.tup.p4.grading.domain.composition.GradeReadiness;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.util.Objects;
import java.util.stream.Collectors;

/**
 * Why a scored result must not be scored: a composition result that breaks the contract or lacks the evidence of a
 * graded component, or a versioned result of a job without a plan. The job closes as {@code INFRA_ERROR} with the
 * agent cause {@code results_invalid} (public {@code INTERNAL_ERROR}, no score): an infrastructure outcome, never a
 * wrong solution. A component without usable evidence ({@code unavailable}) gets the one automatic retry of a
 * retryable {@code INFRA_ERROR} (issue #555); a contract violation would fail the same way again and closes at once.
 *
 * @param unavailable whether a graded component has no usable evidence, rather than a contract violation
 * @param detail fixed text naming the rejection or the components that are not ready, never the result body
 */
record CompositionRefusal(boolean unavailable, String detail) {

    /** Agent cause code of a results document that cannot be read as a valid result (D12). */
    static final String CAUSE_CODE = "results_invalid";

    /** Status the stored result carries: an infrastructure failure, public {@code INTERNAL_ERROR}. */
    private static final String INFRA_ERROR = "INFRA_ERROR";

    /** Same bound as the agent cause detail. */
    private static final int MAX_DETAIL_CHARS = 256;

    /** Writer of the stored result. */
    private static final ObjectMapper MAPPER = new ObjectMapper();

    /**
     * @param detail the rejection, e.g. {@code composition result: SUITE_MISSING}
     * @return a contract violation, closed without retry
     */
    static CompositionRefusal contract(final String detail) {
        return new CompositionRefusal(false, bounded(detail));
    }

    /**
     * @param readiness a readiness that is not gradable
     * @return a refusal naming every graded component that is not ready and its reason
     */
    static CompositionRefusal unavailable(final GradeReadiness readiness) {
        return new CompositionRefusal(true, bounded("composition components not ready: " + readiness.notReady()
                .stream()
                .map(c -> c.componentId() + "=" + reasonOf(c))
                .collect(Collectors.joining(","))));
    }

    private static String bounded(final String detail) {
        Objects.requireNonNull(detail, "detail must not be null");
        return detail.length() > MAX_DETAIL_CHARS ? detail.substring(0, MAX_DETAIL_CHARS) : detail;
    }

    private static String reasonOf(final ComponentReadiness component) {
        return component.reason().name();
    }

    /**
     * @return the result stored instead of the refused one, shaped as an agent {@code INFRA_ERROR}
     */
    String infraErrorResult() {
        final ObjectNode root = MAPPER.createObjectNode();
        root.put("status", INFRA_ERROR);
        root.putObject("cause").put("code", CAUSE_CODE).put("detail", detail);
        return root.toString();
    }
}
