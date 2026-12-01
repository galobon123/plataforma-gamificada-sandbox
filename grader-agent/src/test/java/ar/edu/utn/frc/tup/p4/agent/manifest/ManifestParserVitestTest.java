package ar.edu.utn.frc.tup.p4.agent.manifest;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.function.Consumer;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/** The manifest says how to run the image in runner.kind, and a manifest without the key is a Java job. */
class ManifestParserVitestTest {

    private static final JsonMapper MAPPER = JsonMapper.builder().build();
    private static final String DIGEST = "b".repeat(64);
    private static final String VITEST = """
            {
              "schema_version": 1,
              "job_id": "7",
              "runner": {
                "image": "ghcr.io/org/node22-vitest@sha256:%s",
                "kind": "vitest",
                "limits": {"cpus": 2, "memory_mb": 512, "pids": 128, "timeout_sec": 60, "max_result_bytes": 1048576}
              },
              "material": {"source": "/grading-jobs/7/source.tar", "tests": "/grading-jobs/7/tests.tar",
                           "tests_path": "template/tests/generated"},
              "overlay": "TESTS_OVERRIDE_SOURCE",
              "suites": [
                {"id": "basics", "classes": ["generated.test.js"], "timeout_seconds": 30},
                {"id": "one", "classes": ["other.test.js"], "methods": ["math > adds"], "timeout_seconds": 30}
              ],
              "result": "/grading-jobs/7/result"
            }
            """.formatted(DIGEST);

    private static byte[] edited(Consumer<ObjectNode> change) {
        ObjectNode root = (ObjectNode) MAPPER.readTree(VITEST);
        change.accept(root);
        return MAPPER.writeValueAsString(root).getBytes(StandardCharsets.UTF_8);
    }

    private static ObjectNode runner(ObjectNode root) {
        return (ObjectNode) root.get("runner");
    }

    private static ObjectNode suite(ObjectNode root, int index) {
        return (ObjectNode) root.get("suites").get(index);
    }

    @Test
    void aVitestJobCarriesItsSuitesAsFilesAndNames() throws Exception {
        JobManifest manifest = ManifestParser.parse(VITEST.getBytes(StandardCharsets.UTF_8), "7");

        assertThat(manifest.grading().suites()).isNull();
        assertThat(manifest.grading().vitestSuites()).containsExactly(
                new VitestSuite("basics", List.of("generated.test.js"), List.of(), Duration.ofSeconds(30)),
                new VitestSuite("one", List.of("other.test.js"), List.of("math > adds"), Duration.ofSeconds(30)));
    }

    @Test
    void aVitestSuiteIsNotValidatedAsAJavaClassName() throws Exception {
        // "generated.test.js" is a valid Java binary name, but "tests/it's > ok.test.js" is not: only Vitest reads it.
        byte[] content = edited(root -> ((ArrayNode) suite(root, 0).get("classes")).add("tests/my file.test.js"));

        assertThat(ManifestParser.parse(content, "7").grading().vitestSuites().get(0).files())
                .contains("tests/my file.test.js");
    }

    @Test
    void aManifestWithoutKindIsAJavaJob() throws Exception {
        byte[] content = edited(root -> {
            runner(root).remove("kind");
            root.set("suites", MAPPER.readTree("""
                    [{"id": "basicos", "classes": ["ej4.BasicTest"], "timeout_seconds": 30}]"""));
        });

        JobManifest manifest = ManifestParser.parse(content, "7");

        assertThat(manifest.runner().kind()).isEqualTo(RunnerKind.JUNIT);
        assertThat(manifest.grading().suites()).isNotNull();
        assertThat(manifest.grading().vitestSuites()).isEmpty();
    }

    @Test
    void aJavaKindIsAccepted() throws Exception {
        byte[] content = edited(root -> {
            runner(root).put("kind", "junit");
            root.set("suites", MAPPER.readTree("""
                    [{"id": "basicos", "classes": ["ej4.BasicTest"], "timeout_seconds": 30}]"""));
        });

        assertThat(ManifestParser.parse(content, "7").runner().kind()).isEqualTo(RunnerKind.JUNIT);
    }

    @Test
    void anUnknownKindIsRefused() {
        assertThatThrownBy(() -> ManifestParser.parse(edited(root -> runner(root).put("kind", "python")), "7"))
                .isInstanceOf(ManifestException.class).hasMessageContaining("runner.kind");
    }

    @Test
    void aKindThatIsNotAStringIsRefused() {
        assertThatThrownBy(() -> ManifestParser.parse(edited(root -> runner(root).put("kind", 1)), "7"))
                .isInstanceOf(ManifestException.class).hasMessageContaining("runner.kind must be a string");
    }

    @Test
    void theKindIsCaseSensitive() {
        assertThatThrownBy(() -> ManifestParser.parse(edited(root -> runner(root).put("kind", "VITEST")), "7"))
                .isInstanceOf(ManifestException.class).hasMessageContaining("runner.kind");
    }

    @Test
    void aVitestSuiteThatBreaksItsRulesIsRefusedWithItsPosition() {
        byte[] content = edited(root -> suite(root, 1).set("classes", MAPPER.readTree("[\"../escape.test.js\"]")));

        assertThatThrownBy(() -> ManifestParser.parse(content, "7"))
                .isInstanceOf(ManifestException.class).hasMessageContaining("suites[1]");
    }

    @Test
    void aVitestJobWithoutSuitesIsRefused() {
        byte[] content = edited(root -> root.set("suites", MAPPER.readTree("[]")));

        assertThatThrownBy(() -> ManifestParser.parse(content, "7"))
                .isInstanceOf(ManifestException.class).hasMessageContaining("at least one suite");
    }

    @Test
    void aJavaJobStillRefusesAClassThatIsNotAJavaName() {
        byte[] content = edited(root -> {
            runner(root).remove("kind");
            suite(root, 0).set("classes", MAPPER.readTree("[\"not a class\"]"));
        });

        assertThatThrownBy(() -> ManifestParser.parse(content, "7")).isInstanceOf(ManifestException.class);
    }
}
