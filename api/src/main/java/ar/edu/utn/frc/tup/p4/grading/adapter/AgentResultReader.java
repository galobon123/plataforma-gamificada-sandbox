package ar.edu.utn.frc.tup.p4.grading.adapter;

import ar.edu.utn.frc.tup.p4.grading.domain.composition.CompositionPlan;
import ar.edu.utn.frc.tup.p4.grading.domain.composition.CompositionResultValidator;
import ar.edu.utn.frc.tup.p4.grading.domain.composition.ReportedSuite;
import ar.edu.utn.frc.tup.p4.grading.domain.composition.ResultCheck;
import ar.edu.utn.frc.tup.p4.grading.domain.composition.ResultRejection;
import ar.edu.utn.frc.tup.p4.grading.domain.config.GradingConfig;
import ar.edu.utn.frc.tup.p4.grading.domain.scoring.Compilation;
import ar.edu.utn.frc.tup.p4.grading.domain.scoring.NormalizedResult;
import ar.edu.utn.frc.tup.p4.grading.domain.scoring.NormalizedSuite;
import ar.edu.utn.frc.tup.p4.grading.domain.scoring.NormalizedTest;
import ar.edu.utn.frc.tup.p4.grading.domain.scoring.ScoreCalculator;
import ar.edu.utn.frc.tup.p4.grading.domain.scoring.ScoreResult;
import ar.edu.utn.frc.tup.p4.grading.domain.scoring.SuiteState;
import ar.edu.utn.frc.tup.p4.grading.domain.scoring.TestRef;
import ar.edu.utn.frc.tup.p4.grading.domain.scoring.TestStatus;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/**
 * Bridge between the result JSON the agent stores in the job and the pure
 * scoring of HU-4.2: it reads compilation, suites and tests (HU-4.4) into the
 * domain {@link NormalizedResult} and scores them against the validated
 * grading configuration. It is the piece HU-4.2-T4 needs to turn a stored
 * result into the {@code score_earned} / {@code score_max} of the job.
 *
 * <p>It carries no policy about the job status: deciding whether to score at
 * all (for example, never scoring an {@code INFRA_ERROR} result) belongs to the
 * "result received" step (HU-2.3-T4). This class only answers, given a result
 * JSON and a configuration, what the score is.</p>
 *
 * <p>Reading is lenient, like {@code AgentResultStatus}: a missing, blank or
 * unreadable payload yields an empty {@link NormalizedResult}, and malformed
 * entries are left out instead of failing the whole read.</p>
 */
@SuppressWarnings("PMD.GodClass")
public final class AgentResultReader {

    /** Reader of the result JSON, same lenient tree read as {@code AgentResultStatus}. */
    private static final ObjectMapper MAPPER = new ObjectMapper();

    /** Normalized result of a missing, blank or unreadable payload. */
    private static final NormalizedResult EMPTY_RESULT = new NormalizedResult(null, List.of(), List.of());

    /** Supported composition result schema version: v2. */
    private static final int SCHEMA_VERSION_TWO = 2;

    /** Supported composition result schema version: v3. */
    private static final int SCHEMA_VERSION_THREE = 3;

    /** JSON field name for schema_version. */
    private static final String FIELD_SCHEMA_VERSION = "schema_version";

    /** JSON field name for status. */
    private static final String FIELD_STATUS = "status";

    private AgentResultReader() {
        // Utility class
    }

    /**
     * Reads the agent result JSON into the domain normalized result.
     *
     * @param resultJson the result JSON stored in the job, null or blank when there is none
     * @return compilation, suites and tests; an empty result when the payload is missing or unreadable
     */
    public static NormalizedResult normalized(final String resultJson) {
        if (resultJson == null || resultJson.isBlank()) {
            return EMPTY_RESULT;
        }
        final JsonNode root;
        try {
            root = MAPPER.readTree(resultJson);
        } catch (JsonProcessingException ex) {
            return EMPTY_RESULT;
        }
        if (root == null || root.isNull()) {
            return EMPTY_RESULT;
        }
        return new NormalizedResult(
                readCompilation(root.path("compilation")),
                readSuites(root.path("suites")),
                readTests(root.path("tests")));
    }

    /**
     * Scores the agent result JSON against the grading configuration.
     *
     * @param config validated grading configuration (HU-4.1)
     * @param resultJson the result JSON stored in the job
     * @return the score, with the earned and max totals the job close persists
     * @throws NullPointerException if the configuration is null
     */
    public static ScoreResult score(final GradingConfig config, final String resultJson) {
        return ScoreCalculator.score(config, normalized(resultJson));
    }

    /**
     * Strictly checks a v2 or v3 result against its composition plan. Unlike {@link #normalized(String)}, nothing is
     * skipped: a payload that is missing, unreadable or not a JSON object, a {@code schema_version} that is not
     * the integer 2 or 3, and every suite entry (even a malformed one) is judged, so the result either matches the
     * plan exactly or is rejected as a whole. Provisional wire keys (see the composition foundation doc, D1/D2):
     * root {@code schema_version} and {@code suites[].component_id}.
     *
     * @param plan the composition plan of the job
     * @param resultJson the result JSON stored in the job, null or blank when there is none
     * @return accepted, or the first reason the result must not be scored
     * @throws NullPointerException if the plan is null
     */
    public static ResultCheck checkAgainstPlan(final CompositionPlan plan, final String resultJson) {
        Objects.requireNonNull(plan, "plan must not be null");
        final JsonNode root = readRoot(resultJson);
        if (!isSupportedCompositionVersion(root)) {
            return new ResultCheck(ResultRejection.UNSUPPORTED_RESULT_VERSION);
        }
        final int version = root.path(FIELD_SCHEMA_VERSION).intValue();
        final Set<String> excused = version == SCHEMA_VERSION_THREE
                ? componentsWithoutSuitesOfRoot(root)
                : wholeJobExcuse(plan, root);
        return CompositionResultValidator.validate(plan, version, readReportedSuites(root.path("suites")), excused);
    }

    private static Set<String> wholeJobExcuse(final CompositionPlan plan, final JsonNode root) {
        final Compilation compilation = readCompilation(root.path("compilation"));
        final boolean compilationFailed = compilation != null && !compilation.isOk();
        return compilationFailed ? new HashSet<>(plan.componentIds()) : Set.of();
    }

    /**
     * Component ids whose own compilation did not succeed in a schema_version 3 result (root {@code components}),
     * so their own suites are legitimately absent even though the root {@code compilation} may read {@code OK}.
     *
     * @param resultJson the result JSON, null or blank when there is none
     * @return the excused component ids, empty if every one compiled, version is not 3, or the result carries no {@code components}
     */
    public static Set<String> componentsWithoutSuites(final String resultJson) {
        final JsonNode root = readRoot(resultJson);
        if (root == null || root.path(FIELD_SCHEMA_VERSION).asInt(0) != SCHEMA_VERSION_THREE) {
            return Set.of();
        }
        return componentsWithoutSuitesOfRoot(root);
    }

    private static Set<String> componentsWithoutSuitesOfRoot(final JsonNode root) {
        final Set<String> excused = new HashSet<>();
        for (final JsonNode component : root.path("components")) {
            final String id = textOrNull(component, "component_id");
            if (id == null) {
                continue;
            }
            if (!"OK".equals(textOrEmpty(component.path("compilation"), FIELD_STATUS))) {
                excused.add(id);
            }
        }
        return excused;
    }

    /**
     * Whether the result is a JSON object whose root {@code schema_version} is version 2 or 3.
     *
     * @param resultJson the result JSON stored in the job, null or blank when there is none
     * @return true only for a version 2 or 3 result
     */
    public static boolean declaresSupportedCompositionVersion(final String resultJson) {
        return isSupportedCompositionVersion(readRoot(resultJson));
    }

    /**
     * Whether the result carries a root {@code schema_version}. A v1 result never does, so a result that declares
     * one (whatever its value) must not be read by the lenient v1 path.
     *
     * @param resultJson the result JSON stored in the job, null or blank when there is none
     * @return true when the payload is a JSON object with a {@code schema_version} key
     */
    public static boolean declaresSchemaVersion(final String resultJson) {
        final JsonNode root = readRoot(resultJson);
        return root != null && root.isObject() && root.has(FIELD_SCHEMA_VERSION);
    }

    private static JsonNode readRoot(final String resultJson) {
        if (resultJson == null || resultJson.isBlank()) {
            return null;
        }
        try {
            return MAPPER.readTree(resultJson);
        } catch (JsonProcessingException ex) {
            return null;
        }
    }

    private static boolean isSupportedCompositionVersion(final JsonNode root) {
        if (root == null || !root.isObject()) {
            return false;
        }
        final JsonNode version = root.path(FIELD_SCHEMA_VERSION);
        if (!version.isIntegralNumber() || !version.canConvertToInt()) {
            return false;
        }
        final int value = version.intValue();
        return value == SCHEMA_VERSION_TWO || value == SCHEMA_VERSION_THREE;
    }

    private static List<ReportedSuite> readReportedSuites(final JsonNode node) {
        if (!node.isArray()) {
            return List.of();
        }
        final List<ReportedSuite> suites = new ArrayList<>();
        for (final JsonNode suite : node) {
            suites.add(new ReportedSuite(textOrEmpty(suite, "id"), textOrNull(suite, "component_id")));
        }
        return suites;
    }

    private static Compilation readCompilation(final JsonNode node) {
        if (node.isMissingNode() || node.isNull()) {
            return null;
        }
        return "OK".equals(textOrEmpty(node, FIELD_STATUS)) ? Compilation.ok() : Compilation.failed();
    }

    private static List<NormalizedSuite> readSuites(final JsonNode node) {
        if (!node.isArray()) {
            return List.of();
        }
        final List<NormalizedSuite> suites = new ArrayList<>();
        for (final JsonNode suite : node) {
            final String id = textOrEmpty(suite, "id");
            if (id.isBlank()) {
                continue;
            }
            suites.add(new NormalizedSuite(id, readSuiteState(suite), readDiscovered(suite.path("discovered"))));
        }
        return suites;
    }

    private static SuiteState readSuiteState(final JsonNode suite) {
        final String value = textOrEmpty(suite, FIELD_STATUS);
        for (final SuiteState state : SuiteState.values()) {
            if (state.name().equals(value)) {
                return state;
            }
        }
        return SuiteState.ERROR;
    }

    private static List<TestRef> readDiscovered(final JsonNode node) {
        if (!node.isArray()) {
            return List.of();
        }
        final List<TestRef> refs = new ArrayList<>();
        for (final JsonNode ref : node) {
            final TestRef testRef = readRef(ref);
            if (testRef != null) {
                refs.add(testRef);
            }
        }
        return refs;
    }

    private static TestRef readRef(final JsonNode node) {
        final String className = textOrEmpty(node, "class_name");
        final String methodName = textOrEmpty(node, "method_name");
        if (className.isBlank() || methodName.isBlank()) {
            return null;
        }
        return new TestRef(className, methodName);
    }

    private static List<NormalizedTest> readTests(final JsonNode node) {
        if (!node.isArray()) {
            return List.of();
        }
        final List<NormalizedTest> tests = new ArrayList<>();
        for (final JsonNode test : node) {
            final NormalizedTest normalized = readTest(test);
            if (normalized != null) {
                tests.add(normalized);
            }
        }
        return tests;
    }

    private static NormalizedTest readTest(final JsonNode node) {
        final String suite = textOrEmpty(node, "suite");
        final String className = textOrEmpty(node, "class_name");
        final String methodName = textOrEmpty(node, "method_name");
        final TestStatus status = readTestStatus(node);
        if (suite.isBlank() || className.isBlank() || methodName.isBlank() || status == null) {
            return null;
        }
        return new NormalizedTest(suite, className, methodName, readTags(node.path("tags")), status);
    }

    private static TestStatus readTestStatus(final JsonNode node) {
        final String value = textOrEmpty(node, FIELD_STATUS);
        for (final TestStatus status : TestStatus.values()) {
            if (status.name().equals(value)) {
                return status;
            }
        }
        return null;
    }

    private static List<String> readTags(final JsonNode node) {
        if (!node.isArray()) {
            return List.of();
        }
        final List<String> tags = new ArrayList<>();
        for (final JsonNode tag : node) {
            if (tag.isTextual()) {
                tags.add(tag.asText());
            }
        }
        return tags;
    }

    private static String textOrNull(final JsonNode parent, final String field) {
        final JsonNode value = parent.path(field);
        return value.isTextual() ? value.asText() : null;
    }

    private static String textOrEmpty(final JsonNode parent, final String field) {
        final JsonNode value = parent.path(field);
        return value.isTextual() ? value.asText() : "";
    }
}
