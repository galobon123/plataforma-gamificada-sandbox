package ar.edu.utn.frc.tup.p4.executions.adapter.controller;

import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import jakarta.validation.ValidatorFactory;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.json.JsonMapper;

import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/** HU-9.2-T2: wire shape and Bean Validation of the dry-run request. */
class DryRunRequestTest {

    private static final String VALID_JSON = """
            {
              "grading_config": "schemaVersion: 1\\nprofile: java21-junit\\n",
              "source": { "repo": "utn-tpi-2026/tp-03-dijkstra-solution",
                          "sha": "a1b2c3d4e5f60718293a4b5c6d7e8f9012345678" },
              "tests": { "repo": "utn-tpi-2026/tp-03-dijkstra-tests",
                         "sha": "f7e8d9c0b1a2f3e4d5c6b7a8f9e0d1c2b3a49586", "path": "dijkstra" }
            }
            """;

    private static final String CONFIG = "schemaVersion: 1\n";
    private static final String SHA = "a".repeat(40);

    private static ValidatorFactory factory;
    private static Validator validator;

    private final JsonMapper httpMapper = JsonMapper.builder().build();

    @BeforeAll
    static void setUpValidator() {
        factory = Validation.buildDefaultValidatorFactory();
        validator = factory.getValidator();
    }

    @AfterAll
    static void closeValidator() {
        factory.close();
    }

    @Test
    void deserializesFromSnakeCaseKeys() {
        final DryRunRequest request = httpMapper.readValue(VALID_JSON, DryRunRequest.class);

        assertThat(request.gradingConfig()).isEqualTo("schemaVersion: 1\nprofile: java21-junit\n");
        assertThat(request.source().repo()).isEqualTo("utn-tpi-2026/tp-03-dijkstra-solution");
        assertThat(request.tests().path()).isEqualTo("dijkstra");
    }

    @Test
    void rejectsAMissingGradingConfig() {
        assertThat(paths(request(null, source(), tests()))).containsExactly("gradingConfig");
    }

    @Test
    void rejectsABlankGradingConfig() {
        assertThat(paths(request("   ", source(), tests()))).containsExactly("gradingConfig");
    }

    @Test
    void rejectsAGradingConfigOver262144Characters() {
        assertThat(paths(request("a".repeat(DryRunRequest.MAX_CONFIG_CHARS + 1), source(), tests())))
                .containsExactly("gradingConfig");
    }

    @Test
    void rejectsAMissingSource() {
        assertThat(paths(request(CONFIG, null, tests()))).containsExactly("source");
    }

    @Test
    void rejectsMissingTests() {
        assertThat(paths(request(CONFIG, source(), null))).containsExactly("tests");
    }

    @ParameterizedTest
    @ValueSource(strings = {"a1b2c3d4e5f60718293a4b5c6d7e8f901234567", "A1B2C3D4E5F60718293A4B5C6D7E8F9012345678"})
    void rejectsAMalformedSourceSha(final String sha) {
        final var source = new CreateExecutionRequest.SourceRequest("org/solution", sha);
        assertThat(paths(request(CONFIG, source, tests()))).containsExactly("source.sha");
    }

    @ParameterizedTest
    @ValueSource(strings = {"https://github.com/a/b", "org/with space"})
    void rejectsAMalformedSourceRepo(final String repo) {
        final var source = new CreateExecutionRequest.SourceRequest(repo, SHA);
        assertThat(paths(request(CONFIG, source, tests()))).containsExactly("source.repo");
    }

    @ParameterizedTest
    @ValueSource(strings = {"a/../b", "/dijkstra", "a;b", "a|b"})
    void rejectsAMalformedTestsPath(final String path) {
        final var tests = new CreateExecutionRequest.TestsRequest("org/tests", SHA, path);
        assertThat(paths(request(CONFIG, source(), tests))).containsExactly("tests.path");
    }

    @Test
    void acceptsTheMaximumSizeConfig() {
        assertThat(validator.validate(request("a".repeat(DryRunRequest.MAX_CONFIG_CHARS), source(), tests())))
                .isEmpty();
    }

    @Test
    void acceptsAValidRequest() {
        final DryRunRequest request = httpMapper.readValue(VALID_JSON, DryRunRequest.class);
        assertThat(validator.validate(request)).isEmpty();
    }

    private static DryRunRequest request(final String config, final CreateExecutionRequest.SourceRequest source,
                                         final CreateExecutionRequest.TestsRequest tests) {
        return new DryRunRequest(config, source, tests);
    }

    private static CreateExecutionRequest.SourceRequest source() {
        return new CreateExecutionRequest.SourceRequest("org/solution", SHA);
    }

    private static CreateExecutionRequest.TestsRequest tests() {
        return new CreateExecutionRequest.TestsRequest("org/tests", SHA, "dijkstra");
    }

    /** One entry per violation, so two violations on the same property are not collapsed. */
    private static List<String> paths(final DryRunRequest request) {
        final Set<ConstraintViolation<DryRunRequest>> violations = validator.validate(request);
        return violations.stream().map(v -> v.getPropertyPath().toString()).toList();
    }
}
