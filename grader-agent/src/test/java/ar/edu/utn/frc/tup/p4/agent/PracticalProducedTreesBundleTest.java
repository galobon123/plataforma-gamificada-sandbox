package ar.edu.utn.frc.tup.p4.agent;

import static ar.edu.utn.frc.tup.p4.agent.PracticalStarterBundleTest.bundle;
import static ar.edu.utn.frc.tup.p4.agent.PracticalStarterBundleTest.files;
import static ar.edu.utn.frc.tup.p4.agent.PracticalStarterBundleTest.realVitestReport;
import static ar.edu.utn.frc.tup.p4.agent.PracticalStarterBundleTest.repositoryRoot;
import static ar.edu.utn.frc.tup.p4.agent.PracticalStarterBundleTest.studentSource;
import static ar.edu.utn.frc.tup.p4.agent.PracticalStarterBundleTest.testsTarball;
import static ar.edu.utn.frc.tup.p4.agent.PracticalStarterBundleTest.text;
import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.p4.agent.manifest.JobManifest;
import ar.edu.utn.frc.tup.p4.agent.manifest.ManifestComponentSpec;
import ar.edu.utn.frc.tup.p4.agent.manifest.ManifestParser;
import ar.edu.utn.frc.tup.p4.agent.manifest.RunnerKind;
import ar.edu.utn.frc.tup.p4.agent.manifest.VitestSuite;
import ar.edu.utn.frc.tup.p4.agent.normalize.VitestNormalizer;
import ar.edu.utn.frc.tup.p4.agent.result.NormalizedResult;
import ar.edu.utn.frc.tup.p4.agent.result.SuiteState;
import ar.edu.utn.frc.tup.p4.agent.result.TestRef;
import ar.edu.utn.frc.tup.p4.agent.run.TestsArchive;
import ar.edu.utn.frc.tup.p4.runner.suites.SuiteSpec;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

/**
 * Contract with Practical on the trees it really produces, agent side: the v3 manifests the api builds for
 * {@code api/src/test/resources/practical-produced-trees} (pinned there by {@code PracticalProducedTreesContractTest})
 * are parsed here, and the tests branch Practical committed is repacked under the {@code tests_root} of the added
 * component and assembled into the bundle of its runner, with the starter where that runner looks for it. The C#
 * console starter brings the descriptor pair of the restore image, which references the student project; the web
 * stacks bring the pair of the full-stack fixture. No container is started.
 */
class PracticalProducedTreesBundleTest {

    private static final String JOB_ID = "42";
    private static final String TREES = "api/src/test/resources/practical-produced-trees";
    private static final String CONSOLE_PAIR = "images/dotnet10-mstest/restore/tests/hidden";
    private static final String WEB_PAIR = "test-fixtures/fullstack-web/aspnet/tests/hidden";

    static Stream<String> trees() throws IOException {
        try (Stream<Path> folders = Files.list(repositoryRoot().resolve(TREES))) {
            return folders.filter(Files::isDirectory).map(folder -> folder.getFileName().toString()).sorted()
                    .toList().stream();
        }
    }

    static Stream<String> vitestTrees() throws IOException {
        return trees().filter(name -> name.contains("+javascript-") || name.contains("+typescript-"));
    }

    static Stream<String> cSharpTrees() throws IOException {
        return trees().filter(name -> name.contains("+csharp-"));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("trees")
    @DisplayName("the added component bundles every hidden file Practical wrote for it, and no file of the api")
    void theAddedComponentBundlesItsOwnHiddenTests(String name) throws Exception {
        Path tree = repositoryRoot().resolve(TREES).resolve(name);
        JobManifest manifest = manifest(tree);
        ManifestComponentSpec spec = added(manifest);
        String suiteId = spec.componentId() + "-starter";

        Map<String, byte[]> bundle = bundleOf(tree, manifest, spec);

        Path hidden = tree.resolve("tests/components/" + spec.componentId());
        List<Path> written;
        try (Stream<Path> walk = Files.walk(hidden)) {
            written = walk.filter(Files::isRegularFile).toList();
        }
        // The C# runners assemble the tests under tests/; the others keep the paths below tests_root.
        String prefix = isCSharp(spec) ? "tests/" : "";
        for (Path file : written) {
            String key = prefix + hidden.relativize(file).toString().replace('\\', '/');
            assertThat(bundle).as(key).containsKey(key);
            assertThat(new String(bundle.get(key), StandardCharsets.UTF_8)).as(key).isEqualTo(text(file));
        }
        assertThat(bundle.keySet()).noneMatch(key -> key.contains("StudentQueryTest"));
        assertThat(manifest.suiteComponents()).containsEntry(suiteId, spec.componentId());
        // A class suite runs on its component's runner, a file suite on the vitest list, never both.
        if (spec.runner().kind() == RunnerKind.VITEST) {
            assertThat(manifest.grading().vitestSuites()).extracting(VitestSuite::id).contains(suiteId);
        } else {
            assertThat(manifest.grading().suites().suites()).extracting(SuiteSpec::id).contains(suiteId);
            assertThat(manifest.grading().vitestSuites()).extracting(VitestSuite::id).doesNotContain(suiteId);
        }
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("vitestTrees")
    @DisplayName("a vitest starter selector is exactly the bundle path the report names, so the suite picks it")
    void vitestStarterSelectorMatchesTheBundlePath(String name) throws Exception {
        Path tree = repositoryRoot().resolve(TREES).resolve(name);
        JobManifest manifest = manifest(tree);
        ManifestComponentSpec spec = added(manifest);
        Map<String, byte[]> bundle = bundleOf(tree, manifest, spec);
        VitestSuite starter = manifest.grading().vitestSuites().stream()
                .filter(suite -> suite.id().equals(spec.componentId() + "-starter")).findFirst().orElseThrow();

        String file = starter.files().get(0);
        assertThat(starter.files()).containsExactly(file);
        assertThat(bundle).containsKey(file);
        String describe = spec.componentId() + " starter contract > runs the project tests";
        assertThat(new String(bundle.get(file), StandardCharsets.UTF_8))
                .contains("describe('" + spec.componentId() + " starter contract'");
        NormalizedResult result = new VitestNormalizer()
                .normalize(realVitestReport(file, describe), List.of(starter)).orElseThrow();
        assertThat(result.suites()).singleElement().satisfies(suite -> {
            assertThat(suite.status()).isEqualTo(SuiteState.COMPLETED);
            assertThat(suite.discovered()).containsExactly(new TestRef(file, describe));
        });
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("cSharpTrees")
    @DisplayName("a C# starter carries the Sandbox descriptor pair of its runner: console or web")
    void cSharpStarterCarriesTheDescriptorPairOfItsRunner(String name) throws Exception {
        Path root = repositoryRoot();
        Path tree = root.resolve(TREES).resolve(name);
        JobManifest manifest = manifest(tree);
        ManifestComponentSpec spec = added(manifest);
        boolean console = spec.runner().kind() == RunnerKind.DOTNET;
        Path pair = root.resolve(console ? CONSOLE_PAIR : WEB_PAIR);
        Path hidden = tree.resolve("tests/components/" + spec.componentId() + "/hidden");

        for (String file : List.of("HiddenTests.csproj", "packages.lock.json")) {
            assertThat(text(hidden.resolve(file))).as(file).isEqualTo(text(pair.resolve(file)));
        }
        String descriptor = text(hidden.resolve("HiddenTests.csproj"));
        if (console) {
            // The descriptor references the student project, whose sources travel at src/Exercise next to the tests.
            assertThat(descriptor).contains("<ProjectReference Include=\"../../src/Exercise/Exercise.csproj\" />");
            assertThat(bundleOf(tree, manifest, spec)).containsKey("src/Exercise/Program.cs");
        } else {
            assertThat(descriptor).doesNotContain("ProjectReference");
        }
    }

    private static JobManifest manifest(Path tree) throws Exception {
        return ManifestParser.parse(Files.readAllBytes(tree.resolve("manifest-v3.json")), JOB_ID);
    }

    // The graded component that is not the api: the one the save added.
    private static ManifestComponentSpec added(JobManifest manifest) {
        List<ManifestComponentSpec> graded = manifest.components().stream()
                .filter(component -> component.runner() != null).toList();
        assertThat(graded).extracting(ManifestComponentSpec::componentId).hasSize(2).contains("api");
        return graded.stream().filter(component -> !"api".equals(component.componentId())).findFirst().orElseThrow();
    }

    // The Java runner has its own path in GradingFlow: only the tests are repacked under tests_root.
    private static Map<String, byte[]> bundleOf(Path tree, JobManifest manifest, ManifestComponentSpec spec)
            throws Exception {
        byte[] tests = testsTarball(tree);
        if (spec.runner().kind() == RunnerKind.JUNIT) {
            return files(TestsArchive.repack(tests, spec.testsRoot()));
        }
        List<ManifestComponentSpec> graded = manifest.components().stream()
                .filter(component -> component.runner() != null).toList();
        return bundle(spec, studentSource(graded), tests);
    }

    private static boolean isCSharp(ManifestComponentSpec spec) {
        return spec.runner().kind() == RunnerKind.DOTNET || spec.runner().kind() == RunnerKind.DOTNET_WEB;
    }
}
