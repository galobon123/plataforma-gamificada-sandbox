package ar.edu.utn.frc.tup.p4.executions.adapter.controller;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.constructor.DuplicateKeyException;

import java.io.IOException;
import java.io.Reader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * Validates that OpenAPI and architectural documentation accurately reflect
 * dry-run challenge limits and HTTP 429 Retry-After specifications (HU-9.4-T5).
 */
class DryRunApiContractTest {

    private static final Path OPENAPI_PATH = Path.of("..", "doc-sandbox", "arquitectura", "06-api.openapi.yaml");
    private static final Path ARCH_DOC_PATH = Path.of("..", "doc-sandbox", "arquitectura", "06-api.md");

    private static final String DRY_RUN_PATH = "/api/sandbox/executions/dry-run";
    private static final String RATE_LIMITED_CODE = "SANDBOX_DRY_RUN_RATE_LIMITED";
    private static final String IN_PROGRESS_CODE = "SANDBOX_DRY_RUN_IN_PROGRESS";
    private static final String RETRY_AFTER_HEADER = "Retry-After";

    @Test
    @DisplayName("OpenAPI YAML parses cleanly without structural syntax errors")
    void openApiYamlParsesCleanly() throws IOException {
        final Map<String, Object> root = loadOpenApi();
        assertThat(root).isNotEmpty();
        assertThat(root.get("openapi")).isEqualTo("3.1.0");
    }

    @Test
    @DisplayName("OpenAPI declares POST /api/sandbox/executions/dry-run with valid requestBody and responses")
    @SuppressWarnings("unchecked")
    void openApiDeclaresDryRunPostEndpoint() throws IOException {
        final Map<String, Object> root = loadOpenApi();
        final Map<String, Object> paths = (Map<String, Object>) root.get("paths");
        assertThat(paths).containsKey(DRY_RUN_PATH);

        final Map<String, Object> dryRunPath = (Map<String, Object>) paths.get(DRY_RUN_PATH);
        assertThat(dryRunPath).containsKey("post");

        final Map<String, Object> postOp = (Map<String, Object>) dryRunPath.get("post");
        assertThat(postOp.get("operationId")).isEqualTo("createDryRun");

        final Map<String, Object> requestBody = (Map<String, Object>) postOp.get("requestBody");
        assertThat(requestBody.get("required")).isEqualTo(true);
        final Map<String, Object> reqContent = (Map<String, Object>) requestBody.get("content");
        final Map<String, Object> reqJson = (Map<String, Object>) reqContent.get("application/json");
        final Map<String, Object> reqSchema = (Map<String, Object>) reqJson.get("schema");
        assertThat(reqSchema.get("$ref")).isEqualTo("#/components/schemas/DryRunRequest");

        final Map<String, Object> responses = (Map<String, Object>) postOp.get("responses");
        assertThat(responses).containsKeys("202", "400", "401", "403", "422", "429");

        final Map<String, Object> resp202 = (Map<String, Object>) responses.get("202");
        final Map<String, Object> resp202Content = (Map<String, Object>) resp202.get("content");
        final Map<String, Object> resp202Json = (Map<String, Object>) resp202Content.get("application/json");
        final Map<String, Object> resp202Schema = (Map<String, Object>) resp202Json.get("schema");
        assertThat(resp202Schema.get("$ref")).isEqualTo("#/components/schemas/DryRunAccepted");
    }

    @Test
    @DisplayName("OpenAPI 429 response defines Retry-After header with positive integer schema")
    @SuppressWarnings("unchecked")
    void openApiDryRun429ResponseDefinesRetryAfterHeader() throws IOException {
        final Map<String, Object> postOp = getDryRunPostOperation();
        final Map<String, Object> responses = (Map<String, Object>) postOp.get("responses");
        final Map<String, Object> response429 = (Map<String, Object>) responses.get("429");

        assertThat(response429).containsKey("headers");
        final Map<String, Object> headers = (Map<String, Object>) response429.get("headers");
        assertThat(headers).containsKey(RETRY_AFTER_HEADER);

        final Map<String, Object> retryAfter = (Map<String, Object>) headers.get(RETRY_AFTER_HEADER);
        assertThat(retryAfter.get("required")).isEqualTo(true);

        final Map<String, Object> schema = (Map<String, Object>) retryAfter.get("schema");
        assertThat(schema.get("type")).isEqualTo("integer");
        assertThat(((Number) schema.get("minimum")).intValue()).isEqualTo(1);
    }

    @Test
    @DisplayName("OpenAPI 429 problem+json examples match byte-for-byte with domain codes and details")
    @SuppressWarnings("unchecked")
    void openApiDryRun429ExamplesMatchDomainContract() throws IOException {
        final Map<String, Object> postOp = getDryRunPostOperation();
        final Map<String, Object> responses = (Map<String, Object>) postOp.get("responses");
        final Map<String, Object> response429 = (Map<String, Object>) responses.get("429");

        final Map<String, Object> content = (Map<String, Object>) response429.get("content");
        assertThat(content).containsKey("application/problem+json");

        final Map<String, Object> problemJson = (Map<String, Object>) content.get("application/problem+json");
        assertThat(problemJson).containsKey("examples");

        final Map<String, Object> examples = (Map<String, Object>) problemJson.get("examples");
        assertThat(examples).containsKeys("dryRunRateLimited", "dryRunInProgress");

        // Verify dryRunRateLimited example
        final Map<String, Object> rateLimitedEx = (Map<String, Object>) examples.get("dryRunRateLimited");
        final Map<String, Object> rateLimitedVal = (Map<String, Object>) rateLimitedEx.get("value");
        assertThat(rateLimitedVal.get("status")).isEqualTo(429);
        assertThat(rateLimitedVal.get("code")).isEqualTo(RATE_LIMITED_CODE);
        assertThat(rateLimitedVal.get("title")).isEqualTo(RATE_LIMITED_CODE);
        assertThat(rateLimitedVal.get("type")).isEqualTo("https://tpi.utn.frc/errors/sandbox-dry-run-rate-limited");
        assertThat(rateLimitedVal.get("detail")).isEqualTo("Hourly dry-run limit reached; try again later.");
        assertThat(rateLimitedVal.get("instance")).isEqualTo(DRY_RUN_PATH);
        assertThat((Iterable<?>) rateLimitedVal.get("errors")).isEmpty();

        final Map<String, Object> rateLimitedParams = (Map<String, Object>) rateLimitedVal.get("params");
        assertThat(((Number) rateLimitedParams.get("retryAfterSeconds")).longValue()).isEqualTo(3600L);

        // Verify dryRunInProgress example
        final Map<String, Object> inProgressEx = (Map<String, Object>) examples.get("dryRunInProgress");
        final Map<String, Object> inProgressVal = (Map<String, Object>) inProgressEx.get("value");
        assertThat(inProgressVal.get("status")).isEqualTo(429);
        assertThat(inProgressVal.get("code")).isEqualTo(IN_PROGRESS_CODE);
        assertThat(inProgressVal.get("title")).isEqualTo(IN_PROGRESS_CODE);
        assertThat(inProgressVal.get("type")).isEqualTo("https://tpi.utn.frc/errors/sandbox-dry-run-in-progress");
        assertThat(inProgressVal.get("detail")).isEqualTo("A dry-run is already in progress; try again later.");
        assertThat(inProgressVal.get("instance")).isEqualTo(DRY_RUN_PATH);
        assertThat((Iterable<?>) inProgressVal.get("errors")).isEmpty();

        final Map<String, Object> inProgressParams = (Map<String, Object>) inProgressVal.get("params");
        assertThat(((Number) inProgressParams.get("retryAfterSeconds")).longValue()).isEqualTo(30L);
    }

    @Test
    @DisplayName("OpenAPI 429 examples do not leak private or internal details (Anti-Leak)")
    @SuppressWarnings("unchecked")
    void openApiDryRun429ExamplesDoNotLeakSensitiveData() throws IOException {
        final Map<String, Object> postOp = getDryRunPostOperation();
        final Map<String, Object> responses = (Map<String, Object>) postOp.get("responses");
        final Map<String, Object> response429 = (Map<String, Object>) responses.get("429");
        final Map<String, Object> content = (Map<String, Object>) response429.get("content");
        final Map<String, Object> problemJson = (Map<String, Object>) content.get("application/problem+json");
        final Map<String, Object> examples = (Map<String, Object>) problemJson.get("examples");

        for (Object exampleObj : examples.values()) {
            final Map<String, Object> ex = (Map<String, Object>) exampleObj;
            final Map<String, Object> val = (Map<String, Object>) ex.get("value");
            assertThat(val).doesNotContainKeys("repo", "tests_repo", "tests_path", "job_id", "execution_id", "count");
        }
    }

    @Test
    @DisplayName("Architecture doc 06-api.md documents dry-run endpoints, Section 2.9, and error table codes")
    void archDocContainsDryRunLimitsAndContract() throws IOException {
        final String markdown = Files.readString(ARCH_DOC_PATH);

        // Section 2 endpoints table
        assertThat(markdown).contains("`POST` | `/api/sandbox/executions/dry-run`");
        assertThat(markdown).contains("`GET` | `/api/sandbox/executions/dry-run/{dry_run_id}`");

        // Section 2.9 dedicated architecture documentation
        assertThat(markdown).contains("### 2.9 Prueba con la solución modelo (dry-run)");
        assertThat(markdown).contains("#### Límites de tasa por desafío y respuesta 429 (HU-9.4)");
        assertThat(markdown).contains("(tests_repo, tests_path)");
        assertThat(markdown).contains("is_dry_run = true");
        assertThat(markdown).contains("app.grading.dry-run.max-per-window");
        assertThat(markdown).contains("app.grading.dry-run.window");
        assertThat(markdown).contains("app.grading.dry-run.max-in-flight");
        assertThat(markdown).contains("app.grading.dry-run.in-flight-retry-after");
        assertThat(markdown).contains("Retry-After");

        // Section 4 error table restoration
        assertThat(markdown).contains("`SANDBOX_DRY_RUN_RATE_LIMITED` | `429`");
        assertThat(markdown).contains("`SANDBOX_DRY_RUN_IN_PROGRESS` | `429`");
    }

    @Test
    @DisplayName("OpenAPI components.schemas defines effective DryRunRequest and DryRunAccepted without duplicates")
    @SuppressWarnings("unchecked")
    void openApiSchemasDefineEffectiveDryRunModels() throws IOException {
        final Map<String, Object> root = loadOpenApi();
        final Map<String, Object> components = (Map<String, Object>) root.get("components");
        final Map<String, Object> schemas = (Map<String, Object>) components.get("schemas");

        // Obsolete or duplicate names from previous revisions must not exist
        assertThat(schemas).doesNotContainKey("DryRunAcceptedResponse");
        assertThat(schemas).containsKeys("DryRunRequest", "DryRunAccepted");

        // Validate DryRunRequest constraints
        final Map<String, Object> dryRunReq = (Map<String, Object>) schemas.get("DryRunRequest");
        assertThat(dryRunReq.get("type")).isEqualTo("object");
        assertThat(dryRunReq.get("additionalProperties")).isEqualTo(false);
        final List<String> reqRequired = (List<String>) dryRunReq.get("required");
        assertThat(reqRequired).containsExactlyInAnyOrder("grading_config", "source", "tests");

        final Map<String, Object> reqProps = (Map<String, Object>) dryRunReq.get("properties");
        final Map<String, Object> gradingConfigProp = (Map<String, Object>) reqProps.get("grading_config");
        assertThat(gradingConfigProp.get("type")).isEqualTo("string");
        assertThat(((Number) gradingConfigProp.get("maxLength")).intValue()).isEqualTo(262144);

        final Map<String, Object> sourceProp = (Map<String, Object>) reqProps.get("source");
        assertThat(sourceProp.get("$ref")).isEqualTo("#/components/schemas/SourceRequest");

        final Map<String, Object> testsProp = (Map<String, Object>) reqProps.get("tests");
        assertThat(testsProp.get("$ref")).isEqualTo("#/components/schemas/TestsRequest");

        // Validate DryRunAccepted constraints
        final Map<String, Object> dryRunAccepted = (Map<String, Object>) schemas.get("DryRunAccepted");
        assertThat(dryRunAccepted.get("type")).isEqualTo("object");
        assertThat(dryRunAccepted.get("additionalProperties")).isEqualTo(false);
        final List<String> acceptedRequired = (List<String>) dryRunAccepted.get("required");
        assertThat(acceptedRequired).containsExactlyInAnyOrder("dry_run_id", "status", "config_sha256");

        final Map<String, Object> acceptedProps = (Map<String, Object>) dryRunAccepted.get("properties");
        final Map<String, Object> dryRunIdProp = (Map<String, Object>) acceptedProps.get("dry_run_id");
        assertThat(dryRunIdProp.get("type")).isEqualTo("string");
        assertThat(dryRunIdProp.get("format")).isEqualTo("uuid");

        final Map<String, Object> statusProp = (Map<String, Object>) acceptedProps.get("status");
        assertThat(statusProp.get("const")).isEqualTo("QUEUED");

        final Map<String, Object> configShaProp = (Map<String, Object>) acceptedProps.get("config_sha256");
        assertThat(configShaProp.get("pattern")).isEqualTo("^[0-9a-f]{64}$");
    }

    @Test
    @DisplayName("YAML loader rejects duplicate mapping keys via LoaderOptions")
    void openApiYamlParserRejectsDuplicateKeys() {
        final LoaderOptions options = new LoaderOptions();
        options.setAllowDuplicateKeys(false);
        final Yaml yaml = new Yaml(options);

        final String invalidYaml = "components:\n  schemas:\n    Foo:\n      type: string\n    Foo:\n      type: int\n";
        assertThrows(DuplicateKeyException.class, () -> yaml.load(invalidYaml));
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> getDryRunPostOperation() throws IOException {
        final Map<String, Object> root = loadOpenApi();
        final Map<String, Object> paths = (Map<String, Object>) root.get("paths");
        final Map<String, Object> dryRunPath = (Map<String, Object>) paths.get(DRY_RUN_PATH);
        return (Map<String, Object>) dryRunPath.get("post");
    }

    private Map<String, Object> loadOpenApi() throws IOException {
        final LoaderOptions loaderOptions = new LoaderOptions();
        loaderOptions.setAllowDuplicateKeys(false);
        try (Reader reader = Files.newBufferedReader(OPENAPI_PATH)) {
            return new Yaml(loaderOptions).load(reader);
        }
    }
}
