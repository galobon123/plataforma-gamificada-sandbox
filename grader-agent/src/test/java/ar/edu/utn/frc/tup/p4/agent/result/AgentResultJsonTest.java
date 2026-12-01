package ar.edu.utn.frc.tup.p4.agent.result;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.InputStream;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * The agent result is the contract with the grading module (HU-3.1-T5) and
 * the score (HU-4.2).
 */
class AgentResultJsonTest {

    private static final JsonMapper PARSER = JsonMapper.builder().build();

    static AgentResult exampleResult() {
        TestRef adds = new TestRef("fixture.AddTest", "adds");
        TestRef addsEach = new TestRef("fixture.AddTest", "addsEachValue");
        TestRef loop = new TestRef("fixture.LoopTest", "neverEnds");
        NormalizedResult normalized = new NormalizedResult(
                new Compilation(CompilationState.OK),
                List.of(new NormalizedSuite("calculator", SuiteState.COMPLETED, List.of(adds, addsEach)),
                        new NormalizedSuite("slow", SuiteState.TIMEOUT, List.of(loop))),
                List.of(new NormalizedTest("calculator", adds, List.of("fast"), TestStatus.PASSED),
                        new NormalizedTest("calculator", addsEach, List.of(), TestStatus.FAILED)));
        return AgentResult.completed(normalized, new Evidence("Compiled 2 sources\n", "", false));
    }

    private static JsonNode parse(AgentResult result) {
        return PARSER.readTree(AgentResultJson.render(result));
    }

    private static Set<String> keys(JsonNode node) {
        Set<String> keys = new TreeSet<>();
        node.properties().forEach(entry -> keys.add(entry.getKey()));
        return keys;
    }

    @Test
    void thePostBodyIsTheResultWithTheJobIdAsAStringAtItsRoot() {
        JsonNode body = PARSER.readTree(AgentResultJson.render("42", exampleResult()));

        ObjectNode expected = (ObjectNode) parse(exampleResult());
        expected.put("job_id", "42");
        assertThat(body.path("job_id").isString()).isTrue();
        assertThat(body).isEqualTo(expected);
    }

    @Test
    void theEnvelopeIsExactlyWhatTheJobIdAddsToTheBody() {
        int bare = AgentResultJson.render(exampleResult()).length;

        for (String jobId : List.of("7", "j".repeat(64))) {
            assertThat((long) AgentResultJson.render(jobId, exampleResult()).length)
                    .isEqualTo(bare + AgentResultJson.envelopeBytes(jobId));
        }
    }

    @Test
    void aCompletedResultIsExactlyTheV1Example() throws IOException {
        try (InputStream in = getClass().getResourceAsStream("/contract/agent-result-v1.example.json")) {
            assertThat(parse(exampleResult())).isEqualTo(PARSER.readTree(in));
        }
    }

    @Test
    void eachTestCarriesOnlyTheContractKeysSoNoMessageCanLeak() {
        for (JsonNode test : parse(exampleResult()).get("tests")) {
            assertThat(keys(test)).containsExactlyInAnyOrder("suite", "class_name", "method_name", "tags", "status");
        }
    }

    @Test
    void aTimeoutCarriesOnlyStatusAndEvidence() {
        JsonNode json = parse(AgentResult.timeout(new Evidence("out", "err", false)));

        assertThat(keys(json)).containsExactlyInAnyOrder("status", "evidence");
        assertThat(json.get("status").asString()).isEqualTo("TIMEOUT");
    }

    @Test
    void anOomCarriesOnlyStatusAndEvidence() {
        JsonNode json = parse(AgentResult.oom(new Evidence("", "", false)));

        assertThat(keys(json)).containsExactlyInAnyOrder("status", "evidence");
        assertThat(json.get("status").asString()).isEqualTo("OOM");
    }

    @Test
    void anInfraErrorCarriesStatusCauseAndEvidenceButNoScoringData() {
        JsonNode json = parse(AgentResult.infraError(
                Cause.of(CauseCode.RESULTS_MISSING, "results.json does not exist"), new Evidence("", "boom", false)));

        assertThat(keys(json)).containsExactlyInAnyOrder("status", "cause", "evidence");
        assertThat(json.get("cause").get("code").asString()).isEqualTo("results_missing");
        assertThat(json.get("cause").get("detail").asString()).isEqualTo("results.json does not exist");
    }

    @Test
    void anInfraErrorWithoutEvidenceOmitsTheKey() {
        JsonNode json = parse(AgentResult.infraError(Cause.of(CauseCode.INVALID_RESULT_LIMIT, "too small"), null));

        assertThat(keys(json)).containsExactlyInAnyOrder("status", "cause");
    }

    @Test
    void everyCauseCodeHasItsSnakeCaseWireName() {
        assertThat(List.of(CauseCode.values()).stream().map(CauseCode::wire)).containsExactly(
                "results_missing", "results_not_regular_file", "results_too_large", "results_unreadable",
                "results_invalid", "result_too_large", "invalid_result_limit", "runner_failed", "download_failed",
                "tests_archive_rejected", "source_archive_rejected", "run_folder_unavailable", "runner_unavailable",
                "result_not_delivered", "manifest_rejected", "internal_error", "service_runner_unavailable",
                "service_process_survived", "wall_clock_exceeded");
    }

    @Test
    void compilationWithReasonIncludesReasonOnFailure() {
        NormalizedResult normalized = new NormalizedResult(
                new Compilation(CompilationState.FAILED, "rejected"), List.of(), List.of());
        AgentResult result = AgentResult.completed(normalized, new Evidence("", "", false));

        JsonNode json = parse(result);

        assertThat(json.get("compilation").get("status").asString()).isEqualTo("FAILED");
        assertThat(json.get("compilation").get("reason").asString()).isEqualTo("rejected");
    }

    @Test
    void compilationWithoutReasonOmitsReason() {
        NormalizedResult normalized = new NormalizedResult(
                new Compilation(CompilationState.OK), List.of(), List.of());
        AgentResult result = AgentResult.completed(normalized, new Evidence("", "", false));

        JsonNode json = parse(result);

        assertThat(json.get("compilation").get("status").asString()).isEqualTo("OK");
        assertThat(json.get("compilation").has("reason")).isFalse();
    }
}
