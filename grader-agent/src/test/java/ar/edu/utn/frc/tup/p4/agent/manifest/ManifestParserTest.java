package ar.edu.utn.frc.tup.p4.agent.manifest;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ar.edu.utn.frc.tup.p4.agent.run.RunnerLimits;
import ar.edu.utn.frc.tup.p4.runner.suites.SuiteSpec;
import ar.edu.utn.frc.tup.p4.runner.suites.SuitesFile;
import ar.edu.utn.frc.tup.p4.runner.suites.SuitesSpec;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/** The manifest is untrusted input: it is parsed strictly or refused (HU-3.2-T3). */
class ManifestParserTest {

    private static final JsonMapper MAPPER = JsonMapper.builder().build();
    private static final String DIGEST = "a".repeat(64);
    private static final String GOOD = """
            {
              "schema_version": 1,
              "job_id": "42",
              "runner": {
                "image": "ghcr.io/org/runner-java21-junit@sha256:%s",
                "limits": {"cpus": 2, "memory_mb": 2048, "pids": 512, "timeout_sec": 120,
                           "max_result_bytes": 1048576}
              },
              "material": {"source": "/grading-jobs/42/source.tar", "tests": "/grading-jobs/42/tests.tar",
                           "tests_path": "template/tests/generated"},
              "overlay": "TESTS_OVERRIDE_SOURCE",
              "suites": [
                {"id": "basicos", "classes": ["ej4.BasicTest"], "methods": ["suma"], "timeout_seconds": 120}
              ],
              "result": "/grading-jobs/42/result"
            }
            """.formatted(DIGEST);

    private static byte[] bytes(String json) {
        return json.getBytes(StandardCharsets.UTF_8);
    }

    private static byte[] edited(Consumer<ObjectNode> change) {
        ObjectNode root = (ObjectNode) MAPPER.readTree(GOOD);
        change.accept(root);
        return bytes(MAPPER.writeValueAsString(root));
    }

    private static ObjectNode limits(ObjectNode root) {
        return (ObjectNode) root.get("runner").get("limits");
    }

    private static ObjectNode suite(ObjectNode root) {
        return (ObjectNode) root.get("suites").get(0);
    }

    private static void assertRefused(byte[] content, String mention) {
        assertThatThrownBy(() -> ManifestParser.parse(content, "42"))
                .isInstanceOf(ManifestException.class)
                .hasMessageContaining(mention);
    }

    @Test
    void acceptsTheAgreedExample() throws Exception {
        JobManifest manifest = ManifestParser.parse(bytes(GOOD), "42");

        assertThat(manifest.jobId()).isEqualTo("42");
        assertThat(manifest.runner().image()).isEqualTo("ghcr.io/org/runner-java21-junit@sha256:" + DIGEST);
        assertThat(manifest.runner().limits()).isEqualTo(new RunnerLimits(2, 2048, 512, 120));
        assertThat(manifest.runner().maxResultBytes()).isEqualTo(1_048_576L);
        assertThat(manifest.runner().maxTarballBytes()).isEmpty();
        assertThat(manifest.paths().source()).isEqualTo("/grading-jobs/42/source.tar");
        assertThat(manifest.paths().tests()).isEqualTo("/grading-jobs/42/tests.tar");
        assertThat(manifest.grading().overlay()).isEqualTo(Overlay.TESTS_OVERRIDE_SOURCE);
        assertThat(manifest.grading().suites()).isEqualTo(new SuitesSpec(List.of(
                new SuiteSpec("basicos", List.of("ej4.BasicTest"), List.of("suma"), Duration.ofSeconds(120)))));
        assertThat(manifest.paths().testsPath()).isEqualTo("template/tests/generated");
        assertThat(manifest.paths().result()).isEqualTo("/grading-jobs/42/result");
    }

    @Test
    void dotnetKindKeepsTheExistingSuiteAndWireShape() throws Exception {
        JobManifest manifest = ManifestParser.parse(edited(root ->
                ((ObjectNode) root.get("runner")).put("kind", "dotnet")), "42");
        assertThat(manifest.grading().suites().suites().getFirst().classes()).containsExactly("ej4.BasicTest");
    }

    @Test
    void dotnetWebKindReadsDotnetSuitesAndIsAServiceKind() throws Exception {
        JobManifest manifest = ManifestParser.parse(edited(root ->
                ((ObjectNode) root.get("runner")).put("kind", "dotnet_web")), "42");
        assertThat(manifest.runner().kind()).isEqualTo(RunnerKind.DOTNET_WEB);
        assertThat(manifest.runner().kind().isService()).isTrue();
        assertThat(manifest.runner().kind().isDotnet()).isTrue();
        assertThat(manifest.grading().suites().suites().getFirst().classes()).containsExactly("ej4.BasicTest");
    }

    @Test
    void existingKindsAreNotServices() {
        assertThat(RunnerKind.JUNIT.isService()).isFalse();
        assertThat(RunnerKind.DOTNET.isService()).isFalse();
        assertThat(RunnerKind.DOTNET.isDotnet()).isTrue();
        assertThat(RunnerKind.VITEST.isDotnet()).isFalse();
    }

    @Test
    void methodsAreOptional() throws Exception {
        byte[] content = edited(root -> suite(root).remove("methods"));

        assertThat(ManifestParser.parse(content, "42").grading().suites().suites().get(0).methods()).isEmpty();
    }

    @Test
    void suitesJsonOfAParsedManifestIsAcceptedByTheRunner(@TempDir Path dir) throws Exception {
        JobManifest manifest = ManifestParser.parse(bytes(GOOD), "42");
        Path file = dir.resolve("suites.json");

        Files.write(file, manifest.suitesJson());

        assertThat(SuitesFile.read(file)).isEqualTo(manifest.grading().suites());
        assertThat(new String(manifest.suitesJson(), StandardCharsets.UTF_8))
                .startsWith("{\"schema\":\"sandbox.runner.suites/v1\"");
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "[]", "\"x\"", "{", "null", "{} {}"})
    void refusesWhatIsNotOneJsonObject(String json) {
        assertRefused(bytes(json), "manifest");
    }

    @Test
    void refusesInvalidUtf8() {
        assertRefused(new byte[] {'{', (byte) 0xC3, '}'}, "UTF-8");
    }

    @Test
    void refusesOversizedInputBeforeParsing() {
        assertRefused(new byte[ManifestParser.MAX_BYTES + 1], "bytes");
    }

    @ParameterizedTest
    @CsvSource({
        "root, extra",
        "runner, extra",
        "limits, extra",
        "material, extra",
        "suite, name",
        "suite, points",
        "suite, scoring"
    })
    void refusesUnknownKeysAtEveryLevel(String level, String key) {
        byte[] content = edited(root -> {
            JsonNode target = switch (level) {
                case "root" -> root;
                case "limits" -> limits(root);
                case "suite" -> suite(root);
                default -> root.get(level);
            };
            ((ObjectNode) target).put(key, 1);
        });

        assertRefused(content, "\"" + key + "\"");
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
        "\"job_id\": \"42\",|\"job_id\": \"42\", \"job_id\": \"43\",",
        "\"cpus\": 2,|\"cpus\": 2, \"cpus\": 3,",
        "\"source\":|\"source\": \"/a\", \"source\":",
        "\"id\": \"basicos\",|\"id\": \"x\", \"id\": \"basicos\","
    })
    void refusesRepeatedKeys(String original, String replacement) {
        assertThat(GOOD).contains(original);

        assertRefused(bytes(GOOD.replace(original, replacement)), "not valid JSON");
    }

    @ParameterizedTest
    @ValueSource(strings = {"schema_version", "job_id", "runner", "material", "overlay", "suites", "result"})
    void refusesAMissingTopLevelField(String key) {
        assertRefused(edited(root -> root.remove(key)), key);
    }

    @ParameterizedTest
    @ValueSource(strings = {"image", "limits"})
    void refusesAMissingRunnerField(String key) {
        assertRefused(edited(root -> ((ObjectNode) root.get("runner")).remove(key)), key);
    }

    @ParameterizedTest
    @ValueSource(strings = {"cpus", "memory_mb", "pids", "timeout_sec", "max_result_bytes"})
    void refusesAMissingLimit(String key) {
        assertRefused(edited(root -> limits(root).remove(key)), key);
    }

    @ParameterizedTest
    @ValueSource(strings = {"source", "tests", "tests_path"})
    void refusesAMissingMaterialPath(String key) {
        assertRefused(edited(root -> ((ObjectNode) root.get("material")).remove(key)), key);
    }

    @ParameterizedTest
    @ValueSource(strings = {"id", "classes", "timeout_seconds"})
    void refusesAMissingSuiteField(String key) {
        assertRefused(edited(root -> suite(root).remove(key)), key);
    }

    @Test
    void refusesWrongTypes() {
        assertRefused(edited(root -> root.put("schema_version", "1")), "schema_version");
        assertRefused(edited(root -> root.put("job_id", 42)), "job_id");
        assertRefused(edited(root -> root.put("runner", "x")), "runner");
        assertRefused(edited(root -> root.put("suites", "x")), "suites");
        assertRefused(edited(root -> root.putNull("result")), "result");
        assertRefused(edited(root -> limits(root).put("pids", "512")), "pids");
        assertRefused(edited(root -> limits(root).put("pids", 1.5)), "pids");
        assertRefused(edited(root -> limits(root).put("cpus", "2")), "cpus");
        assertRefused(edited(root -> suite(root).put("classes", "ej4.A")), "classes");
        assertRefused(edited(root -> root.withArray("suites").add("x")), "suites[1]");
    }

    @Test
    void refusesAnUnknownSchemaVersion() {
        assertRefused(edited(root -> root.put("schema_version", 4)), "schema_version");
    }

    // The v3 example: root without runner, declared components (selected + support), suite tagged with selected component.
    private static void compositionV3(ObjectNode root) {
        root.put("schema_version", 3);
        root.remove("runner");
        ArrayNode components = root.putArray("components");

        ObjectNode selected = components.addObject();
        selected.put("component_id", "api-a");
        selected.put("source_root", "backend/api-a");
        selected.put("tests_root", "tests/components/api-a");
        selected.putArray("depends_on").add("db-seed");
        ObjectNode runner = selected.putObject("runner");
        runner.put("image", "ghcr.io/org/runner-java21-junit@sha256:" + DIGEST);
        runner.put("kind", "junit");
        ObjectNode limits = runner.putObject("limits");
        limits.put("cpus", 2);
        limits.put("memory_mb", 2048);
        limits.put("pids", 512);
        limits.put("timeout_sec", 120);
        limits.put("max_result_bytes", 1048576);

        ObjectNode support = components.addObject();
        support.put("component_id", "db-seed");

        root.putArray("selected_components").add("api-a");
        suite(root).put("component_id", "api-a");
    }

    // The v2 example the API builds: one graded component, one support component, the suite on the graded one.
    private static void composition(ObjectNode root) {
        root.put("schema_version", 2);
        ArrayNode components = root.putArray("components");
        components.addObject().put("component_id", "api-a");
        components.addObject().put("component_id", "db-h2");
        root.putArray("selected_components").add("api-a");
        suite(root).put("component_id", "api-a");
    }

    @Test
    void acceptsCompositionV2AndKeepsTheComponentOfEverySuite() throws Exception {
        JobManifest manifest = ManifestParser.parse(edited(ManifestParserTest::composition), "42");

        assertThat(manifest.composition().components()).containsExactly("api-a", "db-h2");
        assertThat(manifest.composition().selectedComponents()).containsExactly("api-a");
        assertThat(manifest.suiteComponents()).containsExactly(Map.entry("basicos", "api-a"));
    }

    @Test
    void aCompositionV2WithoutSourceRootIsGradedFromTheRepositoryRoot() throws Exception {
        JobManifest manifest = ManifestParser.parse(edited(ManifestParserTest::composition), "42");

        assertThat(manifest.composition().sourceRoot()).isNull();
        assertThat(manifest.sourceRoot()).isEmpty();
    }

    @Test
    void acceptsTheSourceRootOfTheSelectedComponentsOfACompositionV2() throws Exception {
        JobManifest manifest = ManifestParser.parse(edited(root -> {
            composition(root);
            ((ObjectNode) root.get("components").get(0)).put("source_root", "components/api-a");
        }), "42");

        assertThat(manifest.composition().sourceRoot()).isEqualTo("components/api-a");
        assertThat(manifest.sourceRoot()).contains("components/api-a");
    }

    @Test
    void refusesASourceRootTheOneContainerOfACompositionV2CannotUse() {
        assertRefused(edited(root -> {
            composition(root);
            ((ObjectNode) root.get("components").get(1)).put("source_root", "components/db-h2");
        }), "only allowed on a selected component");
        assertRefused(edited(root -> {
            composition(root);
            ((ObjectNode) root.get("components").get(0)).put("source_root", "../outside");
        }), "relative folder");
        assertRefused(edited(root -> {
            composition(root);
            ((ObjectNode) root.get("components").get(0)).put("source_root", ".");
        }), "relative folder");
        assertRefused(edited(root -> {
            twoSelectedComponents(root);
            ((ObjectNode) root.get("components").get(0)).put("source_root", "components/api-a");
        }), "share one source_root");
        assertRefused(edited(root -> {
            twoSelectedComponents(root);
            ((ObjectNode) root.get("components").get(0)).put("source_root", "components/api-a");
            ((ObjectNode) root.get("components").get(1)).put("source_root", "components/web-ui");
        }), "share one source_root");
    }

    // Two graded components, each with its own suite, as a v2 job that runs them in one container.
    private static void twoSelectedComponents(ObjectNode root) {
        root.put("schema_version", 2);
        ArrayNode components = root.putArray("components");
        components.addObject().put("component_id", "api-a");
        components.addObject().put("component_id", "web-ui");
        root.putArray("selected_components").add("api-a").add("web-ui");
        suite(root).put("component_id", "api-a");
        ObjectNode second = ((ArrayNode) root.get("suites")).addObject();
        second.put("id", "ui");
        second.putArray("classes").add("ej4.UiTest");
        second.put("timeout_seconds", 30);
        second.put("component_id", "web-ui");
    }

    @Test
    void aVersionOneManifestHasNoSuiteComponents() throws Exception {
        assertThat(ManifestParser.parse(bytes(GOOD), "42").suiteComponents()).isEmpty();
    }

    @Test
    void refusesCompositionKeysInAVersionOneManifest() {
        assertRefused(edited(root -> root.putArray("selected_components").add("api-a")), "schema_version 2");
        assertRefused(edited(root -> suite(root).put("component_id", "api-a")), "schema_version 2");
    }

    @Test
    void refusesAComponentKeyTheApiNeverSends() {
        assertRefused(edited(root -> {
            composition(root);
            ((ObjectNode) root.get("components").get(0)).putArray("supported_stack_versions").add("java21");
        }), "supported_stack_versions");
    }

    @Test
    void refusesACompositionThatBreaksThePlanRules() {
        assertRefused(edited(root -> {
            composition(root);
            ((ObjectNode) root.get("components").get(1)).put("component_id", "api-a");
        }), "repeated component_id");
        assertRefused(edited(root -> {
            composition(root);
            ((ObjectNode) root.get("components").get(1)).put("component_id", "Bad_Id");
        }), "invalid or repeated component_id");
        assertRefused(edited(root -> {
            composition(root);
            root.putArray("selected_components").add("ghost-ui");
        }), "unknown or repeated component_id");
        assertRefused(edited(root -> {
            composition(root);
            root.putArray("selected_components").add("api-a").add("api-a");
        }), "unknown or repeated component_id");
        assertRefused(edited(root -> {
            composition(root);
            suite(root).remove("component_id");
        }), "component_id is required");
        assertRefused(edited(root -> {
            composition(root);
            suite(root).put("component_id", "db-h2");
        }), "not a selected component");
    }

    @Test
    void acceptsSelectedComponentWithoutSuiteInV2() throws Exception {
        JobManifest manifest = ManifestParser.parse(edited(root -> {
            composition(root);
            root.putArray("selected_components").add("api-a").add("db-h2");
        }), "42");
        assertThat(manifest.composition().selectedComponents()).containsExactly("api-a", "db-h2");
        assertThat(manifest.suiteComponents()).containsExactly(Map.entry("basicos", "api-a"));
    }

    @Test
    void namesTheCompositionVersionInsteadOfItsExtraKeys() {
        assertRefused(edited(root -> {
            root.put("schema_version", 2);
            root.putArray("components").addObject().put("component_id", "api-a");
        }), "selected_components");
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "a b", "a/b", "../x", "xxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxx"})
    void refusesAJobIdThatIsNotSafeForAUrl(String jobId) {
        assertRefused(edited(root -> root.put("job_id", jobId)), "job_id");
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "ghcr.io/org/runner:latest",
        "ghcr.io/org/runner@sha256:abc",
        "ghcr.io/org/runner@sha256:AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA",
        "@sha256:aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa",
        ""
    })
    void refusesAnImageNotPinnedByDigest(String image) {
        assertRefused(edited(root -> ((ObjectNode) root.get("runner")).put("image", image)), "runner.image");
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "/a/../b", "/..", "https://evil.example/x", "grading-jobs/42/x", "//host/x", "/a//b", "/a\nb",
        "/a b", "/a?x=1", "/a#f", "/a\\b", "/", "", "/%2e%2e/x", "/./x"
    })
    void refusesAnUnsafePath(String path) {
        assertRefused(edited(root -> ((ObjectNode) root.get("material")).put("source", path)),
                "material.source");
        assertRefused(edited(root -> ((ObjectNode) root.get("material")).put("tests", path)),
                "material.tests");
        assertRefused(edited(root -> root.put("result", path)), "result");
    }

    @Test
    void refusesAPathThatIsTooLong() {
        assertRefused(edited(root -> root.put("result", "/" + "a".repeat(300))), "result");
    }

    @Test
    void refusesALimitTheRunnerWouldRefuse() {
        assertRefused(edited(root -> limits(root).put("memory_mb", 0)), "runner.limits");
    }

    @ParameterizedTest
    @ValueSource(longs = {0, -1})
    void refusesAMaxResultBytesThatIsNotPositive(long value) {
        assertRefused(edited(root -> limits(root).put("max_result_bytes", value)), "max_result_bytes");
    }

    @Test
    void refusesAMaxResultBytesThatDoesNotFitALong() {
        String huge = GOOD.replace("1048576", "99999999999999999999");

        assertRefused(bytes(huge), "max_result_bytes");
    }

    @Test
    void doesNotRangeCheckMaxResultBytesBeyondPositive() throws Exception {
        byte[] content = edited(root -> limits(root).put("max_result_bytes", Long.MAX_VALUE));

        assertThat(ManifestParser.parse(content, "42").runner().maxResultBytes()).isEqualTo(Long.MAX_VALUE);
    }

    @ParameterizedTest
    @ValueSource(strings = {"tests_override_source", "OTHER", ""})
    void refusesAnUnknownOverlay(String overlay) {
        assertRefused(edited(root -> root.put("overlay", overlay)), "overlay");
    }

    @Test
    void refusesMethodsAcrossTwoClasses() {
        byte[] content = edited(root -> suite(root).putArray("classes").add("ej4.A").add("ej4.B"));

        assertRefused(content, "suites[0]");
    }

    @ParameterizedTest
    @ValueSource(longs = {0, 3601, -5})
    void refusesASuiteTimeoutOutOfRange(long seconds) {
        byte[] content = edited(root -> suite(root).put("timeout_seconds", seconds));

        assertRefused(content, "suites[0]");
    }

    @Test
    void refusesNoSuites() {
        assertRefused(edited(root -> root.putArray("suites")), "suites");
    }

    @Test
    void refusesRepeatedSuiteIds() {
        byte[] content = edited(root -> root.withArray("suites").add(suite(root).deepCopy()));

        assertRefused(content, "suites");
    }

    @Test
    void doesNotEchoLongUntrustedKeys() {
        String key = "k".repeat(5000);

        assertThatThrownBy(() -> ManifestParser.parse(edited(root -> root.put(key, 1)), "42"))
                .isInstanceOf(ManifestException.class)
                .satisfies(e -> assertThat(e.getMessage().length()).isLessThan(300));
    }

    @Test
    void readsTheTestsSubtree() throws Exception {
        assertThat(ManifestParser.parse(bytes(GOOD), "42").paths().testsPath())
                .isEqualTo("template/tests/generated");
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "", "/template/tests", "template/tests/", "template//tests", "template/./tests", "template/../tests",
        "..", ".", "a\\b", "a\bb", "a\tb", "a\nb", "/"
    })
    void refusesAnUnsafeTestsPath(String testsPath) {
        assertRefused(edited(root -> ((ObjectNode) root.get("material")).put("tests_path", testsPath)),
                "material.tests_path");
    }

    @Test
    void refusesATestsPathThatIsTooLong() {
        assertRefused(edited(root -> ((ObjectNode) root.get("material")).put("tests_path", "a".repeat(257))),
                "material.tests_path");
    }

    @ParameterizedTest
    @ValueSource(strings = {"/grading-jobs/43/source.tar", "/grading-jobs/420/x", "/other/42/x",
        "/grading-jobs/42", "/grading-jobs/42/", "/source.tar"})
    void refusesAPathOutsideTheJobPrefix(String path) {
        assertRefused(edited(root -> ((ObjectNode) root.get("material")).put("source", path)),
                "material.source");
        assertRefused(edited(root -> ((ObjectNode) root.get("material")).put("tests", path)),
                "material.tests");
        assertRefused(edited(root -> root.put("result", path)), "result");
    }

    @Test
    void refusesAManifestOfAnotherJob() {
        assertThatThrownBy(() -> ManifestParser.parse(bytes(GOOD), "43"))
                .isInstanceOf(ManifestException.class)
                .hasMessageContaining("job_id");
    }

    @Test
    void appendsThePathToTheBaseWithoutLosingItsPath() {
        java.net.URI base = java.net.URI.create("https://dom/api/sandbox/public");

        assertThat(ApiPaths.url(base, "/grading-jobs/42/manifest"))
                .hasToString("https://dom/api/sandbox/public/grading-jobs/42/manifest");
        assertThat(base.resolve("/grading-jobs/42/manifest")).hasToString("https://dom/grading-jobs/42/manifest");
    }

    @Test
    void refusesARepeatedKeyInsideRunner() {
        String repeated = GOOD.replace("\"runner\": {", "\"runner\": {\"image\": \"x\", ");

        assertRefused(bytes(repeated), "repeats a key");
    }

    @ParameterizedTest
    @ValueSource(doubles = {0, -1, 1_000_000_000})
    void refusesCpusOutOfRange(double cpus) {
        assertRefused(edited(root -> limits(root).put("cpus", cpus)), "cpus");
    }

    @Test
    void refusesAZeroRunnerTimeout() {
        assertRefused(edited(root -> limits(root).put("timeout_sec", 0)), "timeout_sec");
    }

    @Test
    void refusesSchemaVersionThatIsNotAWholeNumber() {
        assertRefused(bytes(GOOD.replace("\"schema_version\": 1", "\"schema_version\": 1.0")),
                "schema_version");
        assertRefused(bytes(GOOD.replace("\"schema_version\": 1", "\"schema_version\": true")),
                "schema_version");
    }

    @Test
    void refusesAnImageLongerThanTheLimit() {
        String image = "a".repeat(600) + "@sha256:" + DIGEST;

        assertRefused(edited(root -> ((ObjectNode) root.get("runner")).put("image", image)), "runner.image");
    }

    @Test
    void refusesMoreThanTheMostSuites() {
        byte[] content = edited(root -> {
            root.putArray("suites").removeAll();
            for (int i = 0; i < 101; i++) {
                root.withArray("suites").addObject().put("id", "s" + i).put("timeout_seconds", 1)
                        .putArray("classes").add("p.T" + i);
            }
        });

        assertRefused(content, "suites");
    }

    @Test
    void refusesMethodsThatAreNotAnArrayOfStrings() {
        assertRefused(edited(root -> suite(root).put("methods", "suma")), "methods");
        assertRefused(edited(root -> suite(root).putArray("methods").add(1)), "methods[0]");
    }

    @Test
    void refusesASuiteTimeoutThatIsNotAWholeNumber() {
        assertRefused(edited(root -> suite(root).put("timeout_seconds", "30")), "timeout_seconds");
        assertRefused(edited(root -> suite(root).put("timeout_seconds", 1.5)), "timeout_seconds");
    }

    @Test
    void refusesSuitesThatRenderOverTheRunnerCap() {
        byte[] content = edited(root -> {
            var classes = suite(root).putArray("classes");
            suite(root).remove("methods");
            for (int i = 0; i < 26_000; i++) {
                classes.add("p.C" + i);
            }
        });

        assertThat(content.length).isLessThan(ManifestParser.MAX_BYTES);
        assertRefused(content, "suites");
    }

    @Test
    void acceptsCustomMaxTarballBytes() throws Exception {
        byte[] content = edited(root -> limits(root).put("max_tarball_bytes", 15_728_640L));
        JobManifest manifest = ManifestParser.parse(content, "42");
        assertThat(manifest.runner().maxTarballBytes()).hasValue(15_728_640L);
    }

    @Test
    void refusesZeroMaxTarballBytes() {
        assertRefused(edited(root -> limits(root).put("max_tarball_bytes", 0)), "runner.limits.max_tarball_bytes");
    }

    @Test
    void refusesNegativeMaxTarballBytes() {
        assertRefused(edited(root -> limits(root).put("max_tarball_bytes", -1)), "runner.limits.max_tarball_bytes");
    }

    @Test
    void refusesNonWholeMaxTarballBytes() {
        assertRefused(edited(root -> limits(root).put("max_tarball_bytes", 10.5)), "runner.limits.max_tarball_bytes");
        assertRefused(edited(root -> limits(root).put("max_tarball_bytes", "10485760")), "runner.limits.max_tarball_bytes");
    }

    @Test
    void acceptsMaxTarballBytesAtTheCeiling() throws Exception {
        byte[] content = edited(root -> limits(root).put("max_tarball_bytes", ManifestRunner.MAX_TARBALL_BYTES));
        JobManifest manifest = ManifestParser.parse(content, "42");
        assertThat(manifest.runner().maxTarballBytes()).hasValue(ManifestRunner.MAX_TARBALL_BYTES);
    }

    @Test
    void refusesMaxTarballBytesAboveTheCeiling() {
        byte[] content = edited(root -> limits(root).put("max_tarball_bytes", ManifestRunner.MAX_TARBALL_BYTES + 1));
        assertRefused(content, "runner.limits.max_tarball_bytes must be at most 67108864");
    }

    @Test
    void refusesAHugeMaxTarballBytes() {
        byte[] content = edited(root -> limits(root).put("max_tarball_bytes", 10L * 1024 * 1024 * 1024));
        assertRefused(content, "runner.limits.max_tarball_bytes must be at most");
    }

    @Test
    void acceptsCompositionV3AndRepresentsComponents() throws Exception {
        JobManifest manifest = ManifestParser.parse(edited(ManifestParserTest::compositionV3), "42");

        assertThat(manifest.runner()).isNull();
        assertThat(manifest.composition()).isNull();
        assertThat(manifest.suiteComponents()).containsExactly(Map.entry("basicos", "api-a"));
        assertThat(manifest.components()).hasSize(2);

        ManifestComponentSpec selected = manifest.components().get(0);
        assertThat(selected.componentId()).isEqualTo("api-a");
        assertThat(selected.sourceRoot()).isEqualTo("backend/api-a");
        assertThat(selected.testsRoot()).isEqualTo("tests/components/api-a");
        assertThat(selected.dependsOn()).containsExactly("db-seed");
        assertThat(selected.runner()).isNotNull();
        assertThat(selected.runner().image()).isEqualTo("ghcr.io/org/runner-java21-junit@sha256:" + DIGEST);
        assertThat(selected.runner().kind()).isEqualTo(RunnerKind.JUNIT);

        ManifestComponentSpec support = manifest.components().get(1);
        assertThat(support.componentId()).isEqualTo("db-seed");
        assertThat(support.sourceRoot()).isNull();
        assertThat(support.testsRoot()).isNull();
        assertThat(support.dependsOn()).isNull();
        assertThat(support.runner()).isNull();
    }

    @Test
    void acceptsCompositionV3WithMultipleSelectedComponentsAndMapsEverySuite() throws Exception {
        JobManifest manifest = ManifestParser.parse(edited(root -> {
            compositionV3(root);
            root.putArray("selected_components").add("api-a").add("db-seed");
            ObjectNode support = (ObjectNode) root.get("components").get(1);
            support.put("source_root", "backend/db-seed");
            support.put("tests_root", "tests/components/db-seed");
            support.putArray("depends_on");
            ObjectNode runner = support.putObject("runner");
            runner.put("image", "ghcr.io/org/runner-java21-junit@sha256:" + DIGEST);
            runner.put("kind", "junit");
            ObjectNode limits = runner.putObject("limits");
            limits.put("cpus", 2);
            limits.put("memory_mb", 2048);
            limits.put("pids", 512);
            limits.put("timeout_sec", 120);
            limits.put("max_result_bytes", 1048576);

            ObjectNode secondSuite = root.withArray("suites").addObject();
            secondSuite.put("id", "db-tests");
            secondSuite.put("component_id", "db-seed");
            secondSuite.put("timeout_seconds", 60);
            secondSuite.putArray("classes").add("ej4.DbTest");
        }), "42");

        assertThat(manifest.suiteComponents()).containsExactlyInAnyOrderEntriesOf(Map.of(
                "basicos", "api-a",
                "db-tests", "db-seed"));
    }

    @Test
    void refusesSelectedComponentWithoutRunnerInV3() {
        assertRefused(edited(root -> {
            compositionV3(root);
            ((ObjectNode) root.get("components").get(0)).remove("runner");
        }), "must carry a runner");
    }

    @Test
    void refusesSupportComponentCarryingSourceRootInV3() {
        assertRefused(edited(root -> {
            compositionV3(root);
            ((ObjectNode) root.get("components").get(1)).put("source_root", "backend/db");
        }), "is a support component and must carry only component_id");
    }

    @Test
    void refusesEmptySelectedComponentsInV3() {
        assertRefused(edited(root -> {
            compositionV3(root);
            root.putArray("selected_components");
        }), "selected_components must hold at least one component");
    }

    @Test
    void refusesSuiteWithoutComponentIdInV3() {
        assertRefused(edited(root -> {
            compositionV3(root);
            suite(root).remove("component_id");
        }), "suites[].component_id is required for schema_version 3");
    }

    @Test
    void acceptsSelectedComponentWithoutSuiteInV3() throws Exception {
        JobManifest manifest = ManifestParser.parse(edited(root -> {
            compositionV3(root);
            root.putArray("selected_components").add("api-a").add("db-seed");
            ObjectNode support = (ObjectNode) root.get("components").get(1);
            support.put("source_root", "backend/db-seed");
            support.put("tests_root", "tests/components/db-seed");
            support.putArray("depends_on");
            ObjectNode runner = support.putObject("runner");
            runner.put("image", "ghcr.io/org/runner-java21-junit@sha256:" + DIGEST);
            ObjectNode limits = runner.putObject("limits");
            limits.put("cpus", 2);
            limits.put("memory_mb", 2048);
            limits.put("pids", 512);
            limits.put("timeout_sec", 120);
            limits.put("max_result_bytes", 1048576);
        }), "42");
        assertThat(manifest.components()).extracting(ManifestComponentSpec::componentId)
                .containsExactly("api-a", "db-seed");
        assertThat(manifest.suiteComponents()).containsExactly(Map.entry("basicos", "api-a"));
    }

    @Test
    void refusesRepeatedComponentIdInComponentsInV3() {
        assertRefused(edited(root -> {
            compositionV3(root);
            ((ObjectNode) root.get("components").get(1)).put("component_id", "api-a");
        }), "components contains an invalid or repeated component_id");
    }

    @Test
    void acceptsMixedJunitAndVitestComponentsInV3() throws Exception {
        JobManifest manifest = ManifestParser.parse(edited(root -> {
            compositionV3(root);
            root.putArray("selected_components").add("api-a").add("web-ui");
            ObjectNode vitestComp = (ObjectNode) root.get("components").get(1);
            vitestComp.put("component_id", "web-ui");
            vitestComp.put("source_root", "frontend/web-ui");
            vitestComp.put("tests_root", "tests/components/web-ui");
            vitestComp.putArray("depends_on");
            ObjectNode runner = vitestComp.putObject("runner");
            runner.put("image", "ghcr.io/org/runner-vitest@sha256:" + DIGEST);
            runner.put("kind", "vitest");
            ObjectNode limits = runner.putObject("limits");
            limits.put("cpus", 2);
            limits.put("memory_mb", 2048);
            limits.put("pids", 512);
            limits.put("timeout_sec", 120);
            limits.put("max_result_bytes", 1048576);

            ObjectNode vitestSuite = root.withArray("suites").addObject();
            vitestSuite.put("id", "ui-tests");
            vitestSuite.put("component_id", "web-ui");
            vitestSuite.put("timeout_seconds", 60);
            vitestSuite.putArray("classes").add("src/foo.test.ts");
        }), "42");

        assertThat(manifest.grading().suites()).isNotNull();
        assertThat(manifest.grading().suites().suites()).hasSize(1);
        assertThat(manifest.grading().suites().suites().getFirst().id()).isEqualTo("basicos");
        assertThat(manifest.grading().suites().suites().getFirst().classes()).containsExactly("ej4.BasicTest");

        assertThat(manifest.grading().vitestSuites()).hasSize(1);
        assertThat(manifest.grading().vitestSuites().getFirst().id()).isEqualTo("ui-tests");
        assertThat(manifest.grading().vitestSuites().getFirst().files()).containsExactly("src/foo.test.ts");
    }

    @Test
    void refusesSuiteWithUnknownComponentIdInV3() {
        assertRefused(edited(root -> {
            compositionV3(root);
            suite(root).put("component_id", "unknown-component");
        }), "suites[].component_id is not a selected component");
    }
}
