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
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

/**
 * Contract with Practical on jobs that grade three or four components of mixed runtimes, agent side: the v3 manifests
 * the api builds for {@code api/src/test/resources/practical-multi-component} (pinned there by
 * {@code PracticalMultiComponentContractTest}) are parsed here, and for every graded component the tests branch is
 * repacked under its own {@code tests_root} and assembled into the bundle of its own runner, as
 * {@code GradingFlow.gradePerComponent} does one component after the other. Each bundle carries every hidden file of
 * its component and none of another's; each component gets only the suites mapped to it; a vitest selector is exactly
 * the bundle path the report names. No container is started.
 */
class PracticalMultiComponentBundleTest {

    private static final String JOB_ID = "42";
    private static final String TREES = "api/src/test/resources/practical-multi-component";
    private static final String CONSOLE_PAIR = "images/dotnet10-mstest/restore/tests/hidden";
    private static final String WEB_PAIR = "test-fixtures/fullstack-web/aspnet/tests/hidden";

    /** Trees the api accepts: the refused five-component one has no manifest. */
    static Stream<String> accepted() throws IOException {
        try (Stream<Path> folders = Files.list(repositoryRoot().resolve(TREES))) {
            return folders.filter(folder -> Files.isRegularFile(folder.resolve("manifest-v3.json")))
                    .map(folder -> folder.getFileName().toString()).sorted().toList().stream();
        }
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("accepted")
    @DisplayName("every graded component bundles all of its own hidden files and none of another component's")
    void everyGradedComponentBundlesOnlyItsOwnHiddenTests(String name) throws Exception {
        Path tree = repositoryRoot().resolve(TREES).resolve(name);
        JobManifest manifest = manifest(tree);
        List<ManifestComponentSpec> graded = graded(manifest);
        assertThat(graded).hasSizeBetween(3, 4);
        Map<String, List<Path>> written = new LinkedHashMap<>();
        for (ManifestComponentSpec spec : graded) {
            written.put(spec.componentId(), hiddenFiles(tree, spec.componentId()));
        }

        for (ManifestComponentSpec spec : graded) {
            Map<String, byte[]> bundle = bundleOf(tree, manifest, spec);
            Path hidden = tree.resolve("tests/components/" + spec.componentId());
            // The C# runners assemble the tests under tests/; the others keep the paths below tests_root.
            String prefix = isCSharp(spec) ? "tests/" : "";
            for (Path file : written.get(spec.componentId())) {
                String key = prefix + hidden.relativize(file).toString().replace('\\', '/');
                assertThat(bundle).as(spec.componentId() + ": " + key).containsKey(key);
                assertThat(new String(bundle.get(key), StandardCharsets.UTF_8)).as(key).isEqualTo(text(file));
            }
            // No test source of another component travels here (the C# descriptor pair has the same names in every
            // C# component, so only test sources are compared, by file name).
            written.forEach((other, files) -> {
                if (!other.equals(spec.componentId())) {
                    files.stream().map(file -> file.getFileName().toString())
                            .filter(PracticalMultiComponentBundleTest::isTestSource)
                            .forEach(fileName -> assertThat(bundle.keySet()).as(spec.componentId() + " <- " + other)
                                    .noneMatch(key -> key.endsWith("/" + fileName) || key.equals(fileName)));
                }
            });
        }
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("accepted")
    @DisplayName("each component gets exactly the suites mapped to it, on its own runner's list")
    void everyComponentGetsOnlyItsOwnSuites(String name) throws Exception {
        JobManifest manifest = manifest(repositoryRoot().resolve(TREES).resolve(name));
        List<String> classSuites = manifest.grading().suites() == null ? List.of()
                : manifest.grading().suites().suites().stream().map(SuiteSpec::id).toList();
        List<String> vitestSuites = manifest.grading().vitestSuites().stream().map(VitestSuite::id).toList();

        for (ManifestComponentSpec spec : graded(manifest)) {
            // As GradingFlow.gradeComponent: the component's suites are the ones suite_to_component maps to it.
            List<String> own = manifest.suiteComponents().entrySet().stream()
                    .filter(entry -> spec.componentId().equals(entry.getValue())).map(Map.Entry::getKey).toList();
            String expected = "api".equals(spec.componentId()) ? "students" : spec.componentId() + "-starter";
            assertThat(own).as(spec.componentId()).containsExactly(expected);
            if (spec.runner().kind() == RunnerKind.VITEST) {
                assertThat(vitestSuites).contains(expected);
                assertThat(classSuites).doesNotContain(expected);
            } else {
                assertThat(classSuites).contains(expected);
                assertThat(vitestSuites).doesNotContain(expected);
            }
        }
        // A support component has no suite, so it is never run on its own.
        manifest.components().stream().filter(component -> component.runner() == null)
                .forEach(support -> assertThat(manifest.suiteComponents()).doesNotContainValue(support.componentId()));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("accepted")
    @DisplayName("every vitest starter selector is exactly the bundle path the report names, so its suite picks it")
    void vitestStarterSelectorsMatchTheBundlePath(String name) throws Exception {
        Path tree = repositoryRoot().resolve(TREES).resolve(name);
        JobManifest manifest = manifest(tree);

        for (ManifestComponentSpec spec : graded(manifest)) {
            if (spec.runner().kind() != RunnerKind.VITEST) {
                continue;
            }
            Map<String, byte[]> bundle = bundleOf(tree, manifest, spec);
            VitestSuite starter = manifest.grading().vitestSuites().stream()
                    .filter(suite -> suite.id().equals(spec.componentId() + "-starter")).findFirst().orElseThrow();
            String file = starter.files().get(0);
            assertThat(starter.files()).containsExactly(file);
            assertThat(bundle).as(spec.componentId()).containsKey(file);
            String describe = spec.componentId() + " starter contract > runs the project tests";
            assertThat(new String(bundle.get(file), StandardCharsets.UTF_8))
                    .contains("describe('" + spec.componentId() + " starter contract'");
            NormalizedResult result = new VitestNormalizer()
                    .normalize(realVitestReport(file, describe), List.of(starter)).orElseThrow();
            assertThat(result.suites()).as(spec.componentId()).singleElement().satisfies(suite -> {
                assertThat(suite.status()).isEqualTo(SuiteState.COMPLETED);
                assertThat(suite.discovered()).containsExactly(new TestRef(file, describe));
            });
        }
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("accepted")
    @DisplayName("every C# component carries the descriptor pair of its own runner: console or web")
    void everyCSharpComponentCarriesItsRunnersDescriptorPair(String name) throws Exception {
        Path root = repositoryRoot();
        Path tree = root.resolve(TREES).resolve(name);
        JobManifest manifest = manifest(tree);

        for (ManifestComponentSpec spec : graded(manifest)) {
            if (!isCSharp(spec)) {
                continue;
            }
            boolean console = spec.runner().kind() == RunnerKind.DOTNET;
            Path pair = root.resolve(console ? CONSOLE_PAIR : WEB_PAIR);
            Path hidden = tree.resolve("tests/components/" + spec.componentId() + "/hidden");
            for (String file : List.of("HiddenTests.csproj", "packages.lock.json")) {
                assertThat(text(hidden.resolve(file))).as(spec.componentId() + "/" + file)
                        .isEqualTo(text(pair.resolve(file)));
            }
            if (console) {
                // The console descriptor references the student project, which travels at src/Exercise.
                assertThat(bundleOf(tree, manifest, spec)).as(spec.componentId())
                        .containsKey("src/Exercise/Program.cs");
            }
        }
    }

    private static JobManifest manifest(Path tree) throws Exception {
        return ManifestParser.parse(Files.readAllBytes(tree.resolve("manifest-v3.json")), JOB_ID);
    }

    private static List<ManifestComponentSpec> graded(JobManifest manifest) {
        return manifest.components().stream().filter(component -> component.runner() != null).toList();
    }

    private static List<Path> hiddenFiles(Path tree, String componentId) throws IOException {
        try (Stream<Path> walk = Files.walk(tree.resolve("tests/components/" + componentId))) {
            return walk.filter(Files::isRegularFile).toList();
        }
    }

    // As GradingFlow: the JUnit runner only repacks the tests under tests_root; the others assemble a bundle.
    private static Map<String, byte[]> bundleOf(Path tree, JobManifest manifest, ManifestComponentSpec spec)
            throws Exception {
        byte[] tests = testsTarball(tree);
        if (spec.runner().kind() == RunnerKind.JUNIT) {
            return files(TestsArchive.repack(tests, spec.testsRoot()));
        }
        return bundle(spec, studentSource(graded(manifest)), tests);
    }

    private static boolean isCSharp(ManifestComponentSpec spec) {
        return spec.runner().kind() == RunnerKind.DOTNET || spec.runner().kind() == RunnerKind.DOTNET_WEB;
    }

    private static boolean isTestSource(String fileName) {
        return fileName.endsWith(".cs") || fileName.endsWith(".java") || fileName.contains(".test.");
    }
}
