package ar.edu.utn.frc.tup.p4.agent.result;

import java.util.function.Function;

/** Fits a result in max_result_bytes, cutting only the evidence (D10). */
public final class ResultBudget {

    /** Lowest cap the module may send (D10b). */
    public static final long MIN_RESULT_BYTES = 4096;
    /** Highest cap the module may send: nginx's 2 MiB body limit. */
    public static final long MAX_RESULT_BYTES = 2_097_152;
    /** Most bytes the caller's envelope may take around the result. */
    public static final long MAX_ENVELOPE_BYTES = 2048;
    /** Most bytes of an INFRA_ERROR without evidence (D12). */
    public static final int MAX_BARE_ERROR_BYTES = 512;

    private ResultBudget() {
    }

    /**
     * Tells whether the manifest's cap is inside the contract range.
     *
     * @param maxResultBytes the cap from the manifest
     * @return true when it is in [MIN_RESULT_BYTES, MAX_RESULT_BYTES]
     */
    public static boolean isValidLimit(long maxResultBytes) {
        return maxResultBytes >= MIN_RESULT_BYTES && maxResultBytes <= MAX_RESULT_BYTES;
    }

    /**
     * The result for a cap outside the contract range.
     *
     * @param maxResultBytes the cap from the manifest
     * @return an INFRA_ERROR without evidence
     */
    public static AgentResult invalidLimit(long maxResultBytes) {
        // The module broke the contract: the only result that may exceed
        // the cap it sent, and the only INFRA_ERROR without evidence.
        return AgentResult.infraError(Cause.of(CauseCode.INVALID_RESULT_LIMIT,
                "max_result_bytes " + maxResultBytes + " is outside [" + MIN_RESULT_BYTES + ", "
                        + MAX_RESULT_BYTES + "]"), null);
    }

    /**
     * Fits the result in the budget; the caller checked the cap's range and
     * took its envelope off, so the budget leaves room for a bare error.
     *
     * @param result what the agent would send
     * @param budget bytes the result may take
     * @return the result, its evidence cut, or an INFRA_ERROR
     */
    public static AgentResult fit(AgentResult result, long budget) {
        // Below this a bare error may not fit and the fallback below would
        // recurse forever; the pipeline never asks for less.
        if (budget < MIN_RESULT_BYTES - MAX_ENVELOPE_BYTES) {
            throw new IllegalArgumentException("budget " + budget + " is below "
                    + (MIN_RESULT_BYTES - MAX_ENVELOPE_BYTES));
        }
        AgentResult bounded = boundEvidence(result, budget);
        if (fits(bounded, budget)) {
            return bounded;
        }
        Evidence evidence = bounded.evidence();
        if (evidence != null) {
            String stderr = evidence.stderr();
            String stdout = longestTail(evidence.stdout(),
                    kept -> bounded.withEvidence(new Evidence(kept, stderr, true)), budget);
            if (stdout != null) {
                return bounded.withEvidence(new Evidence(stdout, stderr, true));
            }
            String keptErr = longestTail(stderr,
                    kept -> bounded.withEvidence(new Evidence("", kept, true)), budget);
            if (keptErr != null) {
                return bounded.withEvidence(new Evidence("", keptErr, true));
            }
        }
        // Not even an empty evidence fits: what scores is too large.
        // The error keeps the evidence, cut again to fit (it always does).
        Evidence kept = evidence == null ? new Evidence("", "", false) : evidence;
        return fit(AgentResult.infraError(Cause.of(CauseCode.RESULT_TOO_LARGE,
                "the scoring data does not fit in " + budget + " bytes"), kept), budget);
    }

    // Keeps every render below O(max_result_bytes): a tail longer than the
    // cap cannot fit, as each code point serializes to at least one byte.
    private static AgentResult boundEvidence(AgentResult result, long budget) {
        Evidence evidence = result.evidence();
        if (evidence == null) {
            return result;
        }
        String stdout = lastCodePoints(evidence.stdout(), budget);
        String stderr = lastCodePoints(evidence.stderr(), budget);
        if (stdout.length() == evidence.stdout().length() && stderr.length() == evidence.stderr().length()) {
            return result;
        }
        return result.withEvidence(new Evidence(stdout, stderr, true));
    }

    // The last count code points, or the same text when it has no more.
    // The walk starts at the end and takes count steps: no full scan.
    static String lastCodePoints(String text, long count) {
        int length = text.length();
        if (length <= count) {
            return text;
        }
        int keep = (int) count;
        // Below 2 x keep chars there may be fewer than keep code points;
        // from there up there are always at least keep of them.
        if (length < 2L * keep && text.codePointCount(0, length) <= keep) {
            return text;
        }
        return text.substring(text.offsetByCodePoints(length, -keep));
    }

    private static boolean fits(AgentResult result, long budget) {
        return AgentResultJson.render(result).length <= budget;
    }

    // The longest strictly shorter end of the text whose result fits, or null
    // when nothing can be cut or not even the empty text fits. Longer tails
    // serialize bigger, so a binary search over the code points kept finds it.
    private static String longestTail(String text, Function<String, AgentResult> withTail, long budget) {
        if (text.isEmpty() || !fits(withTail.apply(""), budget)) {
            return null;
        }
        int low = 0;
        // Each kept code point takes at least one byte of the cap.
        int high = (int) Math.min(text.codePointCount(0, text.length()) - 1L, budget);
        while (low < high) {
            int middle = (low + high + 1) >>> 1;
            if (fits(withTail.apply(tail(text, middle)), budget)) {
                low = middle;
            } else {
                high = middle - 1;
            }
        }
        return tail(text, low);
    }

    private static String tail(String text, int codePoints) {
        return text.substring(text.offsetByCodePoints(text.length(), -codePoints));
    }
}
