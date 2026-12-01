package ar.edu.utn.frc.tup.p4.agent.analysis;

import java.util.Set;
import tools.jackson.core.JacksonException;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * {@code analysis-summary.json} of the analysis image (images/java21-pmd/README.md). It is written where student code ran,
 * so it is hostile input: one object with exactly the contract's keys and types, consistent with itself and with the limits
 * the agent asked for, or nothing at all.
 *
 * @param ok            whether the image says PMD ran and reported
 * @param error         the image's error code, null when ok
 * @param errorDetail   short sanitised text from the image, null when absent
 * @param filesAnalysed number of files the image fed to PMD
 * @param pmdExitCode   exit code of PMD, null when it never ran
 * @param pmdVersion    version of the tool
 */
record AnalysisSummary(boolean ok, String error, String errorDetail, int filesAnalysed, Integer pmdExitCode,
        String pmdVersion) {

    /** Most bytes of summary accepted; the real one has about 200. */
    static final int MAX_BYTES = 4096;

    /** Exactly the keys of the contract. */
    private static final Set<String> KEYS = Set.of("tool_status", "error", "error_detail", "files_analysed",
            "pmd_exit_code", "pmd_version", "max_methods", "max_class_lines");
    /** Longest text accepted in a string field. */
    private static final int MAX_TEXT = 200;
    /** PMD exit code: nothing found. */
    private static final int PMD_OK = 0;
    /** PMD exit code: violations found. */
    private static final int PMD_VIOLATIONS = 4;
    /** Fixed message: the content of the file is never quoted. */
    private static final String SHAPE = "analysis-summary.json does not match the image contract";

    /** Strict reader: no duplicate keys, nothing after the object. */
    private static final JsonMapper MAPPER = JsonMapper.builder()
            .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
            .build();

    /**
     * Reads and validates the summary.
     *
     * @param json            the bytes of the file
     * @param maxMethods      limit the agent passed to the image; the summary must echo it
     * @param maxClassLines   limit the agent passed to the image; the summary must echo it
     * @return the summary
     * @throws AnalysisSummaryException if anything is unexpected
     */
    static AnalysisSummary parse(byte[] json, int maxMethods, int maxClassLines) throws AnalysisSummaryException {
        JsonNode root;
        try {
            root = MAPPER.readTree(json);
        } catch (JacksonException e) {
            throw new AnalysisSummaryException("analysis-summary.json is not a single well-formed JSON object", e);
        }
        if (root == null || !root.isObject() || !KEYS.equals(Set.copyOf(root.propertyNames()))
                || root.size() != KEYS.size()) {
            throw new AnalysisSummaryException(SHAPE);
        }
        String status = text(root, "tool_status", false);
        boolean ok = "ok".equals(status);
        if (!ok && !"error".equals(status)) {
            throw new AnalysisSummaryException(SHAPE);
        }
        AnalysisSummary summary = new AnalysisSummary(ok, text(root, "error", true), text(root, "error_detail", true),
                number(root, "files_analysed"), nullableNumber(root, "pmd_exit_code"),
                text(root, "pmd_version", false));
        summary.requireConsistent(root, maxMethods, maxClassLines);
        return summary;
    }

    private void requireConsistent(JsonNode root, int maxMethods, int maxClassLines) throws AnalysisSummaryException {
        Integer echoedMethods = nullableNumber(root, "max_methods");
        Integer echoedLines = nullableNumber(root, "max_class_lines");
        if (ok) {
            boolean exitOk = pmdExitCode != null && (pmdExitCode == PMD_OK || pmdExitCode == PMD_VIOLATIONS);
            boolean echoed = echoedMethods != null && echoedMethods == maxMethods
                    && echoedLines != null && echoedLines == maxClassLines;
            if (error != null || !exitOk || !echoed) {
                throw new AnalysisSummaryException(SHAPE);
            }
        } else if (error == null) {
            // An error summary may carry null limits (invalid_arguments); only ok must echo what was asked.
            throw new AnalysisSummaryException(SHAPE);
        }
    }

    private static String text(JsonNode root, String key, boolean nullable) throws AnalysisSummaryException {
        JsonNode node = root.get(key);
        if (nullable && node.isNull()) {
            return null;
        }
        if (!node.isString() || node.stringValue().length() > MAX_TEXT) {
            throw new AnalysisSummaryException(SHAPE);
        }
        return node.stringValue();
    }

    private static int number(JsonNode root, String key) throws AnalysisSummaryException {
        Integer value = nullableNumber(root, key);
        if (value == null || value < 0) {
            throw new AnalysisSummaryException(SHAPE);
        }
        return value;
    }

    private static Integer nullableNumber(JsonNode root, String key) throws AnalysisSummaryException {
        JsonNode node = root.get(key);
        if (node.isNull()) {
            return null;
        }
        if (!node.isInt()) {
            throw new AnalysisSummaryException(SHAPE);
        }
        return node.intValue();
    }
}
