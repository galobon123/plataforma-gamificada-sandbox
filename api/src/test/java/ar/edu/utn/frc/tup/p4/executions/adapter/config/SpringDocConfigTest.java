package ar.edu.utn.frc.tup.p4.executions.adapter.config;

import ar.edu.utn.frc.tup.p4.sqlcontract.SqlExecutionLimits;
import ar.edu.utn.frc.tup.p4.sqlcontract.SqlJson;
import ar.edu.utn.frc.tup.p4.sqlcontract.SqlOperationInput;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.config.BeanDefinition;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.ClassPathScanningCandidateComponentProvider;
import org.springframework.core.env.Environment;
import org.springframework.core.type.filter.AnnotationTypeFilter;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.web.bind.annotation.RestController;
import org.yaml.snakeyaml.Yaml;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
public class SpringDocConfigTest {

    @LocalServerPort
    private int port;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private Environment environment;

    @Test
    void getDocumentation() throws IOException, InterruptedException {
        HttpClient client = HttpClient.newHttpClient();
        URI uri = URI.create("http://localhost:" + this.port + "/v3/api-docs");
        HttpRequest request = HttpRequest.newBuilder(uri).GET().build();
        HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString());

        assertTrue(response.statusCode() >= 200 && response.statusCode() < 300);
        assertNotNull(response.body());

        JsonNode root = objectMapper.readTree(response.body());

        JsonNode webhook = root.path("webhooks").path("executionCompleted");
        assertFalse(webhook.isMissingNode());
        assertNotNull(webhook.path("post"));

        JsonNode profileIdNode = root.path("components")
                .path("schemas")
                .path("ExecutionCompletedData")
                .path("properties")
                .path("profile_id");
        assertFalse(profileIdNode.isMissingNode());
        assertEquals("string", profileIdNode.path("type").asText());
        assertEquals("java21-junit", profileIdNode.path("example").asText());
        assertTrue(profileIdNode.path("enum").isMissingNode());
        assertTrue(profileIdNode.path("description").asText().contains("informativo, no normativo"));

        JsonNode envelopeProperties = root.path("components").path("schemas")
                .path("ExecutionCompletedPlatformEnvelope").path("properties");
        assertFalse(envelopeProperties.path("event_id").isMissingNode());
        assertTrue(envelopeProperties.path("eventId").isMissingNode());
        JsonNode dataProperties = root.path("components").path("schemas")
                .path("ExecutionCompletedData").path("properties");
        assertFalse(dataProperties.path("execution_id").isMissingNode());
        assertTrue(dataProperties.path("executionId").isMissingNode());
        assertFalse(dataProperties.path("score").path("properties").path("earned").isMissingNode());

        JsonNode sqlPaths = root.path("paths");
        assertTrue(sqlPaths.path("/api/sandbox/sql/operations").path("post").path("responses").has("202"));
        assertTrue(sqlPaths.path("/api/sandbox/sql/operations/{id}").path("delete").path("responses").has("204"));
        assertTrue(sqlPaths.path("/api/sandbox/sql/operations/cancel-visible").path("post").path("responses").has("204"));
        JsonNode sqlInput = root.path("components").path("schemas").path("SqlOperationInput").path("properties");
        for (String field : List.of("schema_version", "operation_id", "exercise_snapshot", "response_snapshot",
                "context_id", "engine_version", "material", "answer", "limits")) {
            assertTrue(sqlInput.has(field), field);
        }
        assertFalse(sqlInput.has("operationId"));
        JsonNode rawSqlObject = root.path("components").path("schemas").path("JsonNode");
        assertEquals("object", rawSqlObject.path("type").asText());
        assertFalse(rawSqlObject.has("properties"), "Jackson implementation members are not SQL wire fields");
        assertTrue(root.path("components").path("schemas").path("SqlOperationView").path("properties").has("runner_image"));
        // The bounds a client violates to get a 400 come from the contract constants, not from hand-written numbers.
        JsonNode sqlLimits = root.path("components").path("schemas").path("SqlExecutionLimits");
        assertEquals(6, sqlLimits.path("required").size());
        assertEquals(SqlExecutionLimits.MAX_WORK_MS, sqlLimits.path("properties").path("dataset_timeout_ms").path("maximum").asLong());
        assertTrue(sqlLimits.path("properties").path("dataset_timeout_ms").path("description").asText()
                .contains("at least statement_timeout_ms"));
        assertEquals(SqlExecutionLimits.MAX_CELLS, sqlLimits.path("properties").path("max_cells").path("maximum").asInt());
        assertEquals("^[0-9a-f]{64}$", sqlInput.path("exercise_snapshot").path("pattern").asText());
        assertEquals(SqlOperationInput.MAX_ANSWER_CHARS, sqlInput.path("answer").path("maxLength").asInt());
        assertEquals(SqlJson.MAX_CONTEXT_CHARS, root.path("components").path("schemas").path("SqlCancelVisible")
                .path("properties").path("context_id").path("maxLength").asInt());
        assertTrue(sqlPaths.path("/api/sandbox/sql/operations").path("post").path("responses").has("404"));
        List<String> documentedPaths = new ArrayList<>();
        root.path("paths").fieldNames().forEachRemaining(documentedPaths::add);
        assertTrue(documentedPaths.contains("/api/sandbox/grading/profiles"));
        assertTrue(documentedPaths.contains("/api/sandbox/admin/pipeline-targets"));
        assertTrue(documentedPaths.contains("/api/sandbox/grading/config/validate"));
        assertTrue(documentedPaths.contains("/api/sandbox/executions/dry-run/{dry_run_id}"));
        assertFalse(documentedPaths.contains("/api/sandbox/executions/dry-run/{dryRunId}"));
        assertTrue(documentedPaths.contains("/api/sandbox/grading/challenges/statistics"));
        assertTrue(documentedPaths.contains("/api/sandbox/admin/executions/{id}/regrade"));
        assertTrue(documentedPaths.contains("/api/sandbox/admin/executions"));
        assertTrue(documentedPaths.contains("/api/sandbox/executions/{id}/evidence"));
        assertTrue(documentedPaths.contains("/api/sandbox/grading/tools"));
        assertTrue(documentedPaths.contains("/api/sandbox/grading/tools/validate"));
        assertEquals(25, documentedPaths.size());
        assertTrue(documentedPaths.stream().noneMatch(path -> path.contains("/grading-jobs")));

        assertFalse(root.path("info").path("title").asText().contains("@project"));
        assertFalse(root.path("info").path("description").asText().contains("@project"));
        assertFalse(root.path("info").path("version").asText().contains("@project"));
        assertFalse("John Doe".equals(root.path("info").path("contact").path("name").asText()));
        assertFalse("dumy@dumy".equals(root.path("info").path("contact").path("email").asText()));

        // Issue 388: optional additive metadata must also reach the published schema.
        JsonNode execution = root.path("components").path("schemas").path("ExecutionResponse");
        for (String field : List.of("created_at", "completed_at", "duration_ms",
                "attempt_id", "source_sha", "profile_id")) {
            assertFalse(execution.path("properties").path(field).isMissingNode(), field);
            assertFalse(execution.path("required").toString().contains("\"" + field + "\""), field);
        }
        assertEquals("date-time", execution.path("properties").path("created_at").path("format").asText());
        assertEquals("int64", execution.path("properties").path("duration_ms").path("format").asText());

        // Issue 565: the denominator of approval_rate and the scan window of the ranking are published.
        JsonNode statistics = root.path("components").path("schemas")
                .path("ChallengeStatisticsResponse").path("properties");
        for (String field : List.of("completed_submissions", "graded_submissions", "results_scanned", "results_window")) {
            assertFalse(statistics.path(field).isMissingNode(), field);
        }
        for (String field : List.of("approved_submissions", "approval_rate")) {
            assertTrue(statistics.path(field).path("deprecated").asBoolean(), field);
        }
        JsonNode statisticsParameters = root.path("paths").path("/api/sandbox/grading/challenges/statistics")
                .path("get").path("parameters");
        boolean passThresholdDeprecated = false;
        for (JsonNode parameter : statisticsParameters) {
            if ("pass_threshold".equals(parameter.path("name").asText())) {
                passThresholdDeprecated = parameter.path("deprecated").asBoolean();
            }
        }
        assertTrue(passThresholdDeprecated, "pass_threshold must be deprecated in OpenAPI");
        // Issue 575: the teacher list is documented with its wire names, not the Java ones.
        JsonNode teacherRow = root.path("components").path("schemas").path("TeacherExecutionResponse");
        for (String field : List.of("execution_id", "attempt_id", "status", "created_at", "completed_at",
                "duration_ms", "error_cause", "regrade_count", "rerunnable")) {
            assertFalse(teacherRow.path("properties").path(field).isMissingNode(), field);
        }
        JsonNode teacherList = root.path("paths").path("/api/sandbox/admin/executions").path("get");
        List<String> teacherParams = new ArrayList<>();
        teacherList.path("parameters").forEach(p -> teacherParams.add(p.path("name").asText()));
        assertTrue(teacherParams.containsAll(List.of("tests_repo", "tests_path", "status", "from", "to",
                "attempt_id", "page", "size")), teacherParams.toString());

        // Issue 557: the generated file goes to target/ and is compared with the versioned one,
        // so a verify never dirties the working tree. Regenerate with -Dswagger.update=true.
        Path generated = Paths.get("target", "swagger.json");
        Files.createDirectories(generated.getParent());
        Files.writeString(generated, response.body());

        Path versioned = Paths.get("..", "docs", "api_doc", "swagger.json");
        if (Boolean.getBoolean("swagger.update")) {
            Files.createDirectories(versioned.getParent());
            Files.writeString(versioned, response.body());
        }
        assertEquals(objectMapper.readTree(Files.readString(versioned)), root,
                "docs/api_doc/swagger.json is stale; regenerate it with"
                        + " ./mvnw -pl api test -Dtest=SpringDocConfigTest -Dswagger.update=true");
    }

    /**
     * Issue 557: the response codes SpringDoc publishes must be exactly those of the normative annex.
     */
    @Test
    @SuppressWarnings("unchecked")
    void responseCodesMatchNormativeAnnex() throws IOException, InterruptedException {
        HttpClient client = HttpClient.newHttpClient();
        URI uri = URI.create("http://localhost:" + this.port + "/v3/api-docs");
        HttpResponse<String> response = client.send(
                HttpRequest.newBuilder(uri).GET().build(), HttpResponse.BodyHandlers.ofString());
        JsonNode generatedPaths = objectMapper.readTree(response.body()).path("paths");

        Path annex = Paths.get("..", "doc-sandbox", "arquitectura", "06-api.openapi.yaml");
        Map<String, Object> yaml;
        try (var reader = Files.newBufferedReader(annex)) {
            yaml = new Yaml().load(reader);
        }
        Map<String, Map<String, Object>> annexPaths = (Map<String, Map<String, Object>>) yaml.get("paths");
        assertFalse(annexPaths.isEmpty());

        List<String> verbs = List.of("get", "post", "put", "delete", "patch");
        int compared = 0;
        for (Map.Entry<String, Map<String, Object>> path : annexPaths.entrySet()) {
            for (String verb : verbs) {
                if (!path.getValue().containsKey(verb)) {
                    continue;
                }
                Map<String, Object> operation = (Map<String, Object>) path.getValue().get(verb);
                Set<String> expected = new TreeSet<>();
                ((Map<Object, Object>) operation.get("responses")).keySet()
                        .forEach(code -> expected.add(String.valueOf(code)));
                Set<String> actual = new TreeSet<>();
                generatedPaths.path(path.getKey()).path(verb).path("responses").fieldNames()
                        .forEachRemaining(actual::add);
                assertEquals(expected, actual, verb.toUpperCase() + " " + path.getKey());
                compared++;
            }
        }
        // Every published operation must be in the annex, so a new endpoint cannot skip it.
        int published = 0;
        for (JsonNode pathItem : generatedPaths) {
            for (String verb : verbs) {
                if (pathItem.has(verb)) {
                    published++;
                }
            }
        }
        assertEquals(published, compared);
    }

    /**
     * REST controllers deliberately left out of {@code springdoc.packages-to-scan}: the agent-facing API,
     * the gateway diagnostics endpoint and the generic error endpoint. Adding a controller outside the
     * scanned packages must be a conscious decision recorded here.
     */
    private static final Set<String> INTENTIONALLY_UNDOCUMENTED = Set.of(
            "ar.edu.utn.frc.tup.p4.grading.adapter.controller.GradingAgentController",
            "ar.edu.utn.frc.tup.p4.security.GatewayDiagnosticsController",
            "ar.edu.utn.frc.tup.p4.shared.errors.ProblemErrorController");

    @Test
    void everyRestControllerIsScannedOrIntentionallyUndocumented() {
        final List<String> scanned = Arrays.stream(
                        environment.getRequiredProperty("springdoc.packages-to-scan").split(","))
                .map(String::trim)
                .toList();
        final ClassPathScanningCandidateComponentProvider provider =
                new ClassPathScanningCandidateComponentProvider(false);
        provider.addIncludeFilter(new AnnotationTypeFilter(RestController.class));
        final List<String> controllers = provider.findCandidateComponents("ar.edu.utn.frc.tup.p4").stream()
                .map(BeanDefinition::getBeanClassName)
                .filter(name -> !name.contains("Test"))
                .toList();

        final List<String> outsideTheList = controllers.stream()
                .filter(name -> scanned.stream().noneMatch(pkg -> name.startsWith(pkg + ".")))
                .filter(name -> !INTENTIONALLY_UNDOCUMENTED.contains(name))
                .toList();
        assertTrue(outsideTheList.isEmpty(),
                "Controllers outside springdoc.packages-to-scan would be missing from the API docs: "
                        + outsideTheList);

        final List<String> emptyPackages = scanned.stream()
                .filter(pkg -> controllers.stream().noneMatch(name -> name.startsWith(pkg + ".")))
                .toList();
        assertTrue(emptyPackages.isEmpty(),
                "springdoc.packages-to-scan lists packages with no REST controller: " + emptyPackages);
    }
}
