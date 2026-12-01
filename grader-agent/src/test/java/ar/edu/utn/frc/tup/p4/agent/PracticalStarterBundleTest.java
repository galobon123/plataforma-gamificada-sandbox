package ar.edu.utn.frc.tup.p4.agent;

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
import ar.edu.utn.frc.tup.p4.agent.run.SourceRoot;
import ar.edu.utn.frc.tup.p4.agent.run.SupervisedJob.RuntimeKind;
import ar.edu.utn.frc.tup.p4.agent.run.TestsArchive;
import ar.edu.utn.frc.tup.p4.runner.suites.SuiteSpec;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import org.apache.commons.compress.archivers.tar.TarArchiveEntry;
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream;
import org.apache.commons.compress.archivers.tar.TarArchiveOutputStream;
import org.apache.commons.compress.compressors.gzip.GzipCompressorOutputStream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * Contract with Practical (spec S2 of component-hidden-tests-graded), agent side: the v3 manifests the api builds
 * for the golden cases ({@code api/src/test/resources/practical-starter-contract}, pinned there by
 * {@code PracticalStarterContractTest}) are parsed here, and for every graded component the tests repository Practical
 * writes is repacked under its {@code tests_root} and assembled into the bundle of its runner, with the starter hidden
 * test where that runner looks for it. No container is started.
 */
class PracticalStarterBundleTest {

    private static final String JOB_ID = "42";
    private static final String GOLDEN = "api/src/test/resources/practical-starter-contract";
    private static final String WRAPPER = "org-challenge-tests-" + "0123456789abcdef".repeat(2) + "01234567/";
    private static final String STUDENT_WRAPPER = "org-challenge-student-" + "fedcba9876543210".repeat(2) + "76543210/";

    /** What each graded component must find in its bundle: its own hidden test, never another component's. */
    private static final Map<String, Map<String, List<String>>> HIDDEN = Map.of(
            "a-aspnet-efcore-api-plus-java-backend", Map.of(
                    "api", List.of("tests/hidden/HiddenTests.csproj", "tests/hidden/packages.lock.json",
                            "tests/hidden/StudentQueryTests.cs"),
                    "java-backend", List.of("src/test/java/ar/edu/utn/hidden/JavaBackendStarterTest.java")),
            "b-spring-api-plus-javascript-backend", Map.of(
                    "api", List.of("src/test/java/ar/edu/utn/hidden/ProductApiTest.java"),
                    "javascript-backend", List.of("hidden/javascript-backend-starter.test.js")),
            "c-aspnet-api-plus-javascript-frontend", Map.of(
                    "api", List.of("tests/hidden/HiddenTests.csproj", "tests/hidden/packages.lock.json",
                            "tests/hidden/ServiceTests.cs"),
                    "javascript-frontend", List.of("tests/hidden/javascript-frontend-starter.test.js")),
            "d-spring-api-plus-csharp-backend", Map.of(
                    "api", List.of("src/test/java/ar/edu/utn/hidden/GreetingApiTest.java"),
                    "csharp-backend", List.of("tests/hidden/HiddenTests.csproj", "tests/hidden/packages.lock.json",
                            "tests/hidden/CsharpBackendStarterTests.cs")));

    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {"a-aspnet-efcore-api-plus-java-backend", "b-spring-api-plus-javascript-backend",
            "c-aspnet-api-plus-javascript-frontend", "d-spring-api-plus-csharp-backend"})
    @DisplayName("every graded component of the api's v3 manifest bundles its own hidden tests")
    void everyGradedComponentBundlesItsOwnHiddenTests(String name) throws Exception {
        Path golden = repositoryRoot().resolve(GOLDEN).resolve(name);
        JobManifest manifest = ManifestParser.parse(Files.readAllBytes(golden.resolve("manifest-v3.json")), JOB_ID);
        byte[] tests = testsTarball(golden);

        Map<String, List<String>> expected = HIDDEN.get(name);
        List<ManifestComponentSpec> graded = manifest.components().stream()
                .filter(component -> component.runner() != null).toList();
        assertThat(graded).extracting(ManifestComponentSpec::componentId)
                .containsExactlyInAnyOrderElementsOf(expected.keySet());
        byte[] source = studentSource(graded);
        for (ManifestComponentSpec spec : graded) {
            Map<String, byte[]> bundle = bundle(spec, source, tests);
            assertThat(bundle).as(spec.componentId()).containsKeys(expected.get(spec.componentId()).toArray(String[]::new));
            // The other component's hidden tests never travel in this bundle.
            expected.forEach((other, files) -> {
                if (!other.equals(spec.componentId())) {
                    files.stream().filter(file -> !file.startsWith("tests/hidden/HiddenTests")
                                    && !file.startsWith("tests/hidden/packages"))
                            .forEach(file -> assertThat(bundle).as(spec.componentId()).doesNotContainKey(file));
                }
            });
            // The suites of the component are the ones the manifest maps to it, whatever their runner.
            assertThat(manifest.suiteComponents()).containsValue(spec.componentId());
        }
    }

    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {"b-spring-api-plus-javascript-backend", "c-aspnet-api-plus-javascript-frontend"})
    @DisplayName("a vitest starter selector is exactly the bundle path the report names, so the suite picks it")
    void vitestStarterSelectorMatchesTheBundlePath(String name) throws Exception {
        Path golden = repositoryRoot().resolve(GOLDEN).resolve(name);
        JobManifest manifest = ManifestParser.parse(Files.readAllBytes(golden.resolve("manifest-v3.json")), JOB_ID);
        ManifestComponentSpec spec = manifest.components().stream()
                .filter(component -> component.runner() != null && component.runner().kind() == RunnerKind.VITEST)
                .findFirst().orElseThrow();
        Map<String, byte[]> bundle = bundle(spec, studentSource(List.of(spec)), testsTarball(golden));
        List<VitestSuite> suites = manifest.grading().vitestSuites();

        assertThat(suites).hasSize(1);
        VitestSuite starter = suites.get(0);
        assertThat(starter.id()).isEqualTo(spec.componentId() + "-starter");
        assertThat(bundle).containsKeys(starter.files().toArray(String[]::new));
        // Vitest names a test by its path from the bundle root (classname), as in the captured real report.
        String file = starter.files().get(0);
        String describe = spec.componentId() + " starter contract > runs the project tests";
        NormalizedResult result = new VitestNormalizer().normalize(realVitestReport(file, describe), suites)
                .orElseThrow();
        assertThat(result.suites()).singleElement().satisfies(suite -> {
            assertThat(suite.status()).isEqualTo(SuiteState.COMPLETED);
            assertThat(suite.discovered()).containsExactly(new TestRef(file, describe));
        });
    }

    static Stream<Arguments> suitesPerCase() {
        return Stream.of(
                Arguments.of("a-aspnet-efcore-api-plus-java-backend",
                        Map.of("students", "api", "java-backend-starter", "java-backend"), Map.of()),
                Arguments.of("b-spring-api-plus-javascript-backend",
                        Map.of("products", "api"), Map.of("javascript-backend-starter", "javascript-backend")),
                Arguments.of("c-aspnet-api-plus-javascript-frontend",
                        Map.of("api", "api"), Map.of("javascript-frontend-starter", "javascript-frontend")),
                Arguments.of("d-spring-api-plus-csharp-backend",
                        Map.of("greeting", "api", "csharp-backend-starter", "csharp-backend"), Map.of()));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("suitesPerCase")
    @DisplayName("JUnit and MSTest starter suites stay on their component's runner, never the vitest list")
    void classSuitesStayOnTheirRunner(String name, Map<String, String> classSuites, Map<String, String> vitestSuites)
            throws Exception {
        Path golden = repositoryRoot().resolve(GOLDEN).resolve(name);
        JobManifest manifest = ManifestParser.parse(Files.readAllBytes(golden.resolve("manifest-v3.json")), JOB_ID);

        assertThat(manifest.grading().suites().suites()).extracting(SuiteSpec::id)
                .containsExactlyInAnyOrderElementsOf(classSuites.keySet());
        assertThat(manifest.grading().vitestSuites()).extracting(VitestSuite::id)
                .containsExactlyInAnyOrderElementsOf(vitestSuites.keySet());
        Map<String, String> all = new LinkedHashMap<>(classSuites);
        all.putAll(vitestSuites);
        assertThat(manifest.suiteComponents()).containsExactlyInAnyOrderEntriesOf(all);
        // The starter suite of a graded starter component is named after that component.
        all.forEach((suite, component) -> {
            if (!"api".equals(component)) {
                assertThat(suite).isEqualTo(component + "-starter");
            }
        });
    }

    @Test
    @DisplayName("the C# starter descriptors are the Sandbox web pair, which references no student project")
    void cSharpDescriptorsAreTheSandboxWebPair() throws IOException {
        Path root = repositoryRoot();
        Path web = root.resolve("test-fixtures/fullstack-web/aspnet/tests/hidden");
        Path console = root.resolve("images/dotnet10-mstest/restore/tests/hidden");
        for (String hidden : List.of("a-aspnet-efcore-api-plus-java-backend/tests/components/api/hidden",
                "c-aspnet-api-plus-javascript-frontend/tests/components/api/hidden",
                "d-spring-api-plus-csharp-backend/tests/components/csharp-backend/hidden")) {
            for (String file : List.of("HiddenTests.csproj", "packages.lock.json")) {
                assertThat(text(root.resolve(GOLDEN).resolve(hidden).resolve(file)))
                        .as(hidden + "/" + file).isEqualTo(text(web.resolve(file)));
            }
        }
        assertThat(text(web.resolve("HiddenTests.csproj"))).doesNotContain("ProjectReference");
        assertThat(text(console.resolve("HiddenTests.csproj")))
                .contains("<ProjectReference Include=\"../../src/Exercise/Exercise.csproj\" />");
    }

    // As GradingFlow.gradeComponentSupervised: reroot the source, repack the tests under tests_root, assemble.
    static Map<String, byte[]> bundle(ManifestComponentSpec spec, byte[] source, byte[] tests)
            throws Exception {
        RuntimeKind kind = SupervisedRuntime.of(spec.runner().kind()).orElseThrow().runtimeKind();
        byte[] componentSource = SourceRoot.reroot(source, spec.sourceRoot());
        byte[] testsTar = TestsArchive.repack(tests, spec.testsRoot(), kind.testLanguage());
        return files(kind.assemble(componentSource, testsTar));
    }

    // A monorepo of the student with the minimal project each runner needs under components/<id>.
    static byte[] studentSource(List<ManifestComponentSpec> graded) {
        Map<String, String> files = new LinkedHashMap<>();
        files.put("README.md", "student repository");
        for (ManifestComponentSpec spec : graded) {
            String root = spec.sourceRoot() + "/";
            switch (spec.runner().kind()) {
                case DOTNET, DOTNET_WEB -> {
                    files.put(root + "src/Exercise/Exercise.csproj", "<Project Sdk=\"Microsoft.NET.Sdk.Web\" />");
                    files.put(root + "src/Exercise/Program.cs", "var app = WebApplication.Create(args); app.Run();");
                }
                case JAVA_WEB, JUNIT -> {
                    files.put(root + "pom.xml", "<project/>");
                    files.put(root + "src/main/java/demo/Application.java", "package demo; class Application {}");
                }
                case VITEST -> {
                    files.put(root + "index.html", "<script type=\"module\" src=\"/src/main.js\"></script>");
                    files.put(root + "src/main.js", "export const ready = true;");
                }
                default -> throw new IllegalStateException(spec.runner().kind().toString());
            }
        }
        Map<String, String> wrapped = new LinkedHashMap<>();
        files.forEach((path, content) -> wrapped.put(STUDENT_WRAPPER + path, content));
        return tarGz(wrapped);
    }

    // The tests repository as GitHub serves it: the whole tests tree inside the wrapper folder.
    static byte[] testsTarball(Path golden) throws IOException {
        Map<String, String> entries = new LinkedHashMap<>();
        try (Stream<Path> files = Files.walk(golden.resolve("tests"))) {
            for (Path file : files.filter(Files::isRegularFile).sorted().toList()) {
                entries.put(WRAPPER + golden.relativize(file).toString().replace('\\', '/'), text(file));
            }
        }
        return tarGz(entries);
    }

    private static byte[] tarGz(Map<String, String> entries) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (TarArchiveOutputStream tar = new TarArchiveOutputStream(new GzipCompressorOutputStream(out))) {
            tar.setLongFileMode(TarArchiveOutputStream.LONGFILE_POSIX);
            for (Map.Entry<String, String> entry : entries.entrySet()) {
                byte[] body = entry.getValue().getBytes(StandardCharsets.UTF_8);
                TarArchiveEntry header = new TarArchiveEntry(entry.getKey());
                header.setSize(body.length);
                tar.putArchiveEntry(header);
                tar.write(body);
                tar.closeArchiveEntry();
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return out.toByteArray();
    }

    static Map<String, byte[]> files(byte[] tar) throws IOException {
        Map<String, byte[]> files = new LinkedHashMap<>();
        try (TarArchiveInputStream in = new TarArchiveInputStream(new ByteArrayInputStream(tar))) {
            TarArchiveEntry entry = in.getNextEntry();
            while (entry != null) {
                if (!entry.isDirectory()) {
                    files.put(entry.getName(), in.readAllBytes());
                }
                entry = in.getNextEntry();
            }
        }
        return files;
    }

    /**
     * The {@code junit.xml} vitest 3.2.7 really wrote in the {@code node22-vitest} image
     * ({@code src/test/resources/vitest/junit-mixed.xml}, see its README), with its {@code tests/other.spec.js} test
     * renamed to the given file and {@code describe > it} path. Everything else (header, the other test file, a
     * failure, a skip, {@code classname} without {@code ./}) is the captured shape.
     */
    static byte[] realVitestReport(String file, String describe) throws IOException {
        String captured;
        try (InputStream in = PracticalStarterBundleTest.class.getResourceAsStream("/vitest/junit-mixed.xml")) {
            captured = new String(in.readAllBytes(), StandardCharsets.UTF_8).replace("\r\n", "\n");
        }
        String capturedFile = "tests/other.spec.js";
        String capturedName = "other file &gt; works";
        assertThat(captured).as("captured vitest report").contains("classname=\"" + capturedFile + "\"")
                .contains("name=\"" + capturedName + "\"");
        String escaped = describe.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
                .replace("\"", "&quot;");
        return captured.replace(capturedFile, file).replace(capturedName, escaped).getBytes(StandardCharsets.UTF_8);
    }

    // Line endings as Practical writes them: LF, whatever the checkout did.
    static String text(Path file) throws IOException {
        return Files.readString(file, StandardCharsets.UTF_8).replace("\r\n", "\n");
    }

    static Path repositoryRoot() {
        Path root = Path.of("").toAbsolutePath();
        while (!Files.isDirectory(root.resolve(GOLDEN))) {
            root = root.getParent();
            if (root == null) {
                throw new IllegalStateException("golden cases not found");
            }
        }
        return root;
    }
}
