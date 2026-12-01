package ar.edu.utn.frc.tup.p4.executions.adapter.controller;

import ar.edu.utn.frc.tup.p4.shared.TestsScope;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.Yaml;

import java.io.IOException;
import java.io.Reader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Validates alignment between the canonical backend code contracts and OpenAPI specification
 * in {@code 06-api.openapi.yaml} (Auditoría develop: A3-001, A3-002, A3-004, A3-007).
 */
class OpenApiContractAlignmentTest {

    private static final Path OPENAPI_PATH = Path.of("..", "doc-sandbox", "arquitectura", "06-api.openapi.yaml");

    /** Issue 388: the hand-maintained contract keeps all metadata optional. */
    @Test
    @SuppressWarnings("unchecked")
    void executionMetadataIsOptionalAndTyped() throws IOException {
        final Map<String, Object> root = loadOpenApi();
        final Map<String, Object> components = (Map<String, Object>) root.get("components");
        final Map<String, Object> schemas = (Map<String, Object>) components.get("schemas");
        final Map<String, Object> execution = (Map<String, Object>) schemas.get("Execution");
        final Map<String, Object> properties = (Map<String, Object>) execution.get("properties");
        assertThat((java.util.List<String>) execution.get("required")).containsExactly("execution_id", "status");
        for (final String field : java.util.List.of("created_at", "completed_at", "duration_ms",
                "attempt_id", "source_sha", "profile_id")) {
            assertThat(properties).containsKey(field);
        }
        assertThat((Map<String, Object>) properties.get("created_at")).containsEntry("format", "date-time");
        assertThat((Map<String, Object>) properties.get("completed_at")).containsEntry("format", "date-time");
        assertThat((Map<String, Object>) properties.get("duration_ms")).containsEntry("format", "int64");
    }

    /** Issue 565: the hand-maintained contract publishes the denominator and the scan window. */
    @Test
    @SuppressWarnings("unchecked")
    void challengeStatisticsPublishesGradedSubmissionsAndTheScanWindow() throws IOException {
        final Map<String, Object> root = loadOpenApi();
        final Map<String, Object> components = (Map<String, Object>) root.get("components");
        final Map<String, Object> schemas = (Map<String, Object>) components.get("schemas");
        final Map<String, Object> statistics = (Map<String, Object>) schemas.get("ChallengeStatisticsResponse");
        final Map<String, Object> properties = (Map<String, Object>) statistics.get("properties");

        assertThat(properties).containsKeys("graded_submissions", "results_scanned", "results_window");
        assertThat((List<String>) statistics.get("required"))
                .contains("graded_submissions", "results_scanned", "results_window");
    }

    @Test
    @DisplayName("TestsRequest.path in OpenAPI matches TestsScope length and regex pattern")
    @SuppressWarnings("unchecked")
    void testsRequestPathMatchesCanonicalCodeConstraints() throws IOException {
        final Map<String, Object> root = loadOpenApi();
        final Map<String, Object> components = (Map<String, Object>) root.get("components");
        final Map<String, Object> schemas = (Map<String, Object>) components.get("schemas");
        final Map<String, Object> testsRequest = (Map<String, Object>) schemas.get("TestsRequest");
        final Map<String, Object> properties = (Map<String, Object>) testsRequest.get("properties");
        final Map<String, Object> pathSchema = (Map<String, Object>) properties.get("path");

        assertThat(((Number) pathSchema.get("maxLength")).intValue())
                .as("TestsRequest.path maxLength must match TestsScope.TESTS_PATH_MAX_LENGTH")
                .isEqualTo(TestsScope.TESTS_PATH_MAX_LENGTH);

        assertThat(pathSchema.get("pattern"))
                .as("TestsRequest.path pattern must match TestsScope.TESTS_PATH_PATTERN")
                .isEqualTo(TestsScope.TESTS_PATH_PATTERN);
    }

    @Test
    @DisplayName("Repository fields scoped by TestsScope match TestsScope.REPO_PATTERN in OpenAPI")
    @SuppressWarnings("unchecked")
    void testsScopeRepoFieldsMatchCanonicalPattern() throws IOException {
        final Map<String, Object> root = loadOpenApi();
        final Map<String, Object> components = (Map<String, Object>) root.get("components");
        final Map<String, Object> schemas = (Map<String, Object>) components.get("schemas");

        for (final String[] field : new String[][] {
                {"SourceRequest", "repo"}, {"TestsRequest", "repo"}, {"TargetAssignmentRequest", "tests_repo"},
                {"PipelineTargetCreate", "repo"}, {"PipelineTargetUpdate", "repo"}}) {
            final Map<String, Object> schema = (Map<String, Object>) schemas.get(field[0]);
            final Map<String, Object> properties = (Map<String, Object>) schema.get("properties");
            final Map<String, Object> repoSchema = (Map<String, Object>) properties.get(field[1]);
            assertThat(repoSchema.get("pattern"))
                    .as("%s.%s pattern must match TestsScope.REPO_PATTERN", field[0], field[1])
                    .isEqualTo(TestsScope.REPO_PATTERN);
        }

        final Map<String, Object> paths = (Map<String, Object>) root.get("paths");
        final Map<String, Object> assignment = (Map<String, Object>) paths.get("/api/sandbox/grading/targets/assignment");
        final Map<String, Object> getOp = (Map<String, Object>) assignment.get("get");
        final List<Map<String, Object>> parameters = (List<Map<String, Object>>) getOp.get("parameters");
        final Map<String, Object> testsRepo = parameters.stream()
                .filter(p -> "tests_repo".equals(p.get("name")))
                .findFirst()
                .orElseThrow();
        assertThat(((Map<String, Object>) testsRepo.get("schema")).get("pattern"))
                .as("GET assignment tests_repo pattern must match TestsScope.REPO_PATTERN")
                .isEqualTo(TestsScope.REPO_PATTERN);
    }

    @Test
    @DisplayName("OpenAPI schema for tests.path rejects strings over 256 chars and accepts up to 256 chars")
    @SuppressWarnings("unchecked")
    void openApiTestsPathLengthConstraintSimulation() throws IOException {
        final Map<String, Object> root = loadOpenApi();
        final Map<String, Object> components = (Map<String, Object>) root.get("components");
        final Map<String, Object> schemas = (Map<String, Object>) components.get("schemas");
        final Map<String, Object> testsRequest = (Map<String, Object>) schemas.get("TestsRequest");
        final Map<String, Object> properties = (Map<String, Object>) testsRequest.get("properties");
        final Map<String, Object> pathSchema = (Map<String, Object>) properties.get("path");

        final int maxLength = ((Number) pathSchema.get("maxLength")).intValue();
        final String patternStr = (String) pathSchema.get("pattern");
        final Pattern pattern = Pattern.compile(patternStr);

        final String path300 = "a".repeat(300);
        assertThat(path300.length() <= maxLength).isFalse();

        final String path256 = "a".repeat(256);
        assertThat(path256.length() <= maxLength).isTrue();
        assertThat(pattern.matcher(path256).matches()).isTrue();
    }

    @ParameterizedTest
    @ValueSource(strings = {".", "./tests", "a/./b", "tests/.", "..", "a/../b", "/tests", "tests/", "a//b"})
    @DisplayName("OpenAPI tests.path regex rejects single dot and traversal segments")
    @SuppressWarnings("unchecked")
    void openApiTestsPathPatternRejectsInvalidSegments(final String candidate) throws IOException {
        final Map<String, Object> root = loadOpenApi();
        final Map<String, Object> components = (Map<String, Object>) root.get("components");
        final Map<String, Object> schemas = (Map<String, Object>) components.get("schemas");
        final Map<String, Object> testsRequest = (Map<String, Object>) schemas.get("TestsRequest");
        final Map<String, Object> properties = (Map<String, Object>) testsRequest.get("properties");
        final Map<String, Object> pathSchema = (Map<String, Object>) properties.get("path");

        final String patternStr = (String) pathSchema.get("pattern");
        final Pattern pattern = Pattern.compile(patternStr);

        assertThat(pattern.matcher(candidate).matches())
                .as("Pattern %s should reject candidate '%s'", patternStr, candidate)
                .isFalse();
    }

    @ParameterizedTest
    @ValueSource(strings = {"tests", "challenges/ej1", "a.b/c_d-e", ".hidden/tests", "tests/v1."})
    @DisplayName("OpenAPI tests.path regex accepts valid relative paths")
    @SuppressWarnings("unchecked")
    void openApiTestsPathPatternAcceptsValidSegments(final String candidate) throws IOException {
        final Map<String, Object> root = loadOpenApi();
        final Map<String, Object> components = (Map<String, Object>) root.get("components");
        final Map<String, Object> schemas = (Map<String, Object>) components.get("schemas");
        final Map<String, Object> testsRequest = (Map<String, Object>) schemas.get("TestsRequest");
        final Map<String, Object> properties = (Map<String, Object>) testsRequest.get("properties");
        final Map<String, Object> pathSchema = (Map<String, Object>) properties.get("path");

        final String patternStr = (String) pathSchema.get("pattern");
        final Pattern pattern = Pattern.compile(patternStr);

        assertThat(pattern.matcher(candidate).matches())
                .as("Pattern %s should accept candidate '%s'", patternStr, candidate)
                .isTrue();
    }

    @Test
    @DisplayName("POST /api/sandbox/executions and GET /api/sandbox/executions/{id} declare 401 and 403 responses")
    @SuppressWarnings("unchecked")
    void executionsEndpointsDeclare401And403Responses() throws IOException {
        final Map<String, Object> root = loadOpenApi();
        final Map<String, Object> paths = (Map<String, Object>) root.get("paths");

        // POST /api/sandbox/executions
        final Map<String, Object> postExecutions = (Map<String, Object>) paths.get("/api/sandbox/executions");
        final Map<String, Object> postOp = (Map<String, Object>) postExecutions.get("post");
        final Map<String, Object> postResponses = (Map<String, Object>) postOp.get("responses");

        assertThat(postResponses).containsKeys("401", "403");
        assertProblemResponseRef(postResponses.get("401"));
        assertProblemResponseRef(postResponses.get("403"));

        // GET /api/sandbox/executions/{id}
        final Map<String, Object> getExecutions = (Map<String, Object>) paths.get("/api/sandbox/executions/{id}");
        final Map<String, Object> getOp = (Map<String, Object>) getExecutions.get("get");
        final Map<String, Object> getResponses = (Map<String, Object>) getOp.get("responses");

        assertThat(getResponses).containsKeys("401", "403");
        assertProblemResponseRef(getResponses.get("401"));
        assertProblemResponseRef(getResponses.get("403"));
    }

    @Test
    @DisplayName("OpenAPI declares 25 paths matching sandbox endpoints, including SQL operations")
    @SuppressWarnings("unchecked")
    void openApiPathsMatchExpectedSandboxEndpoints() throws IOException {
        final Map<String, Object> root = loadOpenApi();
        final Map<String, Object> paths = (Map<String, Object>) root.get("paths");

        assertThat(paths.keySet()).containsExactlyInAnyOrder(
                "/api/sandbox/sql/operations",
                "/api/sandbox/sql/operations/capability",
                "/api/sandbox/sql/operations/cancel-visible",
                "/api/sandbox/sql/operations/{id}",
                "/api/sandbox/sql/operations/{id}/retry",
                "/api/sandbox/executions",
                "/api/sandbox/executions/{id}",
                "/api/sandbox/executions/{id}/evidence",
                "/api/sandbox/executions/dry-run",
                "/api/sandbox/executions/dry-run/{dry_run_id}",
                "/api/sandbox/admin/executions",
                "/api/sandbox/grading/config/validate",
                "/api/sandbox/grading/profiles",
                "/api/sandbox/grading/tools",
                "/api/sandbox/grading/tools/validate",
                "/api/sandbox/grading/challenges/statistics",
                "/api/sandbox/grading/targets/assignment",
                "/api/sandbox/admin/executions/{id}/regrade",
                "/api/sandbox/admin/grading/profiles",
                "/api/sandbox/admin/grading/profiles/{id}",
                "/api/sandbox/admin/grading/profiles/{id}/activate",
                "/api/sandbox/admin/grading/profiles/{id}/deactivate",
                "/api/sandbox/admin/pipeline-targets",
                "/api/sandbox/admin/pipeline-targets/{id}",
                "/api/sandbox/admin/pipeline-targets/{id}/default"
        );
    }

    @Test
    @DisplayName("ExecutionAccepted.status is the ExecutionStatus ref, not a QUEUED const (issue #457)")
    @SuppressWarnings("unchecked")
    void executionAcceptedStatusUsesExecutionStatusRef() throws IOException {
        final Map<String, Object> root = loadOpenApi();
        final Map<String, Object> components = (Map<String, Object>) root.get("components");
        final Map<String, Object> schemas = (Map<String, Object>) components.get("schemas");
        final Map<String, Object> accepted = (Map<String, Object>) schemas.get("ExecutionAccepted");
        final Map<String, Object> properties = (Map<String, Object>) accepted.get("properties");
        final Map<String, Object> status = (Map<String, Object>) properties.get("status");

        assertThat(status)
                .as("status must ref ExecutionStatus because a replay returns the real persisted state")
                .containsEntry("$ref", "#/components/schemas/ExecutionStatus");
        assertThat(status).doesNotContainKey("const");
    }

    @Test
    @DisplayName("Issue 555: the regrade endpoint documents its statuses, Retry-After and the idempotency key")
    @SuppressWarnings("unchecked")
    void regradeEndpointIsDocumented() throws IOException {
        final Map<String, Object> root = loadOpenApi();
        final Map<String, Object> paths = (Map<String, Object>) root.get("paths");
        final Map<String, Object> path = (Map<String, Object>) paths.get("/api/sandbox/admin/executions/{id}/regrade");
        final Map<String, Object> post = (Map<String, Object>) path.get("post");

        assertThat(post).containsEntry("operationId", "regradeExecution");
        assertThat((List<Map<String, Object>>) post.get("parameters"))
                .anySatisfy(p -> assertThat(p).containsEntry("$ref", "#/components/parameters/IdempotencyKey"));
        final Map<String, Object> responses = (Map<String, Object>) post.get("responses");
        assertThat(responses.keySet()).containsExactlyInAnyOrder("202", "401", "403", "404", "409", "422", "429");
        final Map<String, Object> tooMany = (Map<String, Object>) responses.get("429");
        assertThat((Map<String, Object>) tooMany.get("headers")).containsKey("Retry-After");
        for (final String problem : List.of("401", "403", "404", "409", "422", "429")) {
            assertProblemResponseRef(responses.get(problem));
        }
    }

    @Test
    @DisplayName("Issue 555: 06-api.md lists the regrade endpoint and its error code")
    void apiGuideDocumentsTheRegradeEndpoint() throws IOException {
        final String guide = Files.readString(Path.of("..", "doc-sandbox", "arquitectura", "06-api.md"));

        assertThat(guide).contains("POST` | `/api/sandbox/admin/executions/{id}/regrade")
                .contains("SANDBOX_EXECUTION_NOT_REGRADABLE");
    }

    /** Issue 575: the teacher list documented by hand keeps the wire names and the challenge key rules. */
    @Test
    @SuppressWarnings("unchecked")
    void teacherExecutionListMatchesTheCode() throws IOException {
        final Map<String, Object> root = loadOpenApi();
        final Map<String, Object> schemas = (Map<String, Object>) ((Map<String, Object>) root.get("components"))
                .get("schemas");
        final Map<String, Object> row = (Map<String, Object>) schemas.get("TeacherExecution");
        final List<String> wireNames = java.util.Arrays.stream(TeacherExecutionResponse.class.getDeclaredFields())
                .filter(f -> !java.lang.reflect.Modifier.isStatic(f.getModifiers()))
                .map(f -> f.getAnnotation(com.fasterxml.jackson.annotation.JsonProperty.class) == null
                        ? f.getName() : f.getAnnotation(com.fasterxml.jackson.annotation.JsonProperty.class).value())
                .toList();
        assertThat(((Map<String, Object>) row.get("properties")).keySet()).containsExactlyInAnyOrderElementsOf(wireNames);
        assertThat((List<String>) row.get("required")).containsExactlyInAnyOrder(
                "execution_id", "attempt_id", "status", "created_at", "regrade_count", "rerunnable");

        final Map<String, Object> paths = (Map<String, Object>) root.get("paths");
        final Map<String, Object> get = (Map<String, Object>) ((Map<String, Object>) paths
                .get("/api/sandbox/admin/executions")).get("get");
        final List<Map<String, Object>> parameters = (List<Map<String, Object>>) get.get("parameters");
        assertThat(parameters).extracting(p -> p.get("name")).containsExactlyInAnyOrder(
                "tests_repo", "tests_path", "status", "from", "to", "attempt_id", "page", "size");
        for (final Map<String, Object> parameter : parameters) {
            final Map<String, Object> schema = (Map<String, Object>) parameter.get("schema");
            if ("tests_repo".equals(parameter.get("name"))) {
                assertThat(schema.get("pattern")).isEqualTo(TestsScope.REPO_PATTERN);
            }
            if ("tests_path".equals(parameter.get("name"))) {
                assertThat(schema.get("pattern")).isEqualTo(TestsScope.TESTS_PATH_PATTERN);
            }
        }
    }

    @SuppressWarnings("unchecked")
    private void assertProblemResponseRef(final Object responseObj) {
        assertThat(responseObj).isInstanceOf(Map.class);
        final Map<String, Object> resp = (Map<String, Object>) responseObj;
        final Map<String, Object> content = (Map<String, Object>) resp.get("content");
        assertThat(content).containsKey("application/problem+json");
        final Map<String, Object> problemJson = (Map<String, Object>) content.get("application/problem+json");
        final Map<String, Object> schema = (Map<String, Object>) problemJson.get("schema");
        assertThat(schema.get("$ref")).isEqualTo("#/components/schemas/Problem");
    }

    private Map<String, Object> loadOpenApi() throws IOException {
        final LoaderOptions loaderOptions = new LoaderOptions();
        loaderOptions.setAllowDuplicateKeys(false);
        try (Reader reader = Files.newBufferedReader(OPENAPI_PATH)) {
            return new Yaml(loaderOptions).load(reader);
        }
    }
}
