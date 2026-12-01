package ar.edu.utn.frc.tup.p4.agent.run;

import ar.edu.utn.frc.tup.p4.agent.ResultPipeline;
import ar.edu.utn.frc.tup.p4.agent.result.AgentResult;
import ar.edu.utn.frc.tup.p4.agent.result.CompilationState;
import ar.edu.utn.frc.tup.p4.agent.result.TestStatus;
import ar.edu.utn.frc.tup.p4.runner.suites.SuiteSpec;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.LinkedHashMap;
import java.util.Arrays;
import java.util.stream.Stream;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import static org.assertj.core.api.Assertions.assertThat;

/** Opt-in real image test: production bundle, supervisor script and agent result pipeline. */
@EnabledIfSystemProperty(named = "sandbox.dotnet.integration", matches = "true")
class DotnetContainerIntegrationTest {
    @TempDir
    private Path temporary;

    @ParameterizedTest
    @MethodSource("scenarios")
    void gradesWithTheRealImageAndClosedNetwork(String scenario) throws Exception {
        Path root = Path.of("").toAbsolutePath();
        while (!Files.isDirectory(root.resolve("test-fixtures/csharp"))) {
            root = root.getParent();
            if (root == null) {
                throw new IllegalStateException("fixture not found");
            }
        }
        Path fixture = root.resolve("test-fixtures/csharp");
        TarFixtures.Builder source = new TarFixtures.Builder();
        TarFixtures.Builder tests = new TarFixtures.Builder();
        try (var paths = Files.walk(fixture)) {
            for (Path file : paths.filter(Files::isRegularFile).toList()) {
                String name = fixture.relativize(file).toString().replace('\\', '/');
                String content = Files.readString(file);
                if (name.equals("src/Exercise/Solution.cs")) {
                    content = (scenario.equals("incorrect") || scenario.endsWith("projectattack")) ? content : content.replace("left - right", "left + right");
                    content = scenario.equals("compile") ? content.replace("left + right", ";") : content;
                    content = scenario.startsWith("timeout") ? content.replace("=> left + right;",
                            "{ while (true) { System.Threading.Thread.Sleep(100); } }") : content;
                    if (scenario.equals("longtest")) {
                        content = content.replace("=> left + right;",
                                "{ if (left > 0) System.Threading.Thread.Sleep(22000); return left + right; }");
                    }
                }
                if (name.equals("src/Exercise/Exercise.csproj") && scenario.endsWith("projectattack")) {
                    content = maliciousProject(content);
                }
                if (name.equals("src/Exercise/Exercise.csproj") && scenario.equals("restore")) {
                    content = content.replace("net10.0", "net99.0");
                }
                if (name.equals("src/Exercise/Exercise.csproj") && scenario.equals("console")) {
                    content = content.replace("<TargetFramework>", "<OutputType>Exe</OutputType><TargetFramework>");
                }
                if (name.equals("src/Exercise/Exercise.csproj") && scenario.equals("msbuild")) {
                    content = content.replace("</Project>", "<Target Name=\"Reject\" BeforeTargets=\"CoreCompile\">"
                            + "<Error Text=\"Invalid student project\" /></Target></Project>");
                }
                if (name.equals("src/Exercise/Exercise.csproj") && scenario.startsWith("buildsignal")) {
                    String signal = scenario.equals("buildsignaloom") ? "KILL" : "XCPU";
                    content = content.replace("</Project>", "<Target Name=\"Signal\" BeforeTargets=\"CoreCompile\">"
                            + "<Exec Command=\"kill -s " + signal + " $PPID\" /></Target></Project>");
                }
                if (name.equals("src/Exercise/Exercise.csproj") && scenario.equals("package")) {
                    content = content.replace("</Project>", "<ItemGroup><PackageReference Include=\"Unknown.Package\" "
                            + "Version=\"1.0.0\" /></ItemGroup></Project>");
                }
                if (name.equals("src/Exercise/packages.lock.json") && scenario.equals("lock")) {
                    content = content.replace("net10.0", "net9.0");
                }
                if (name.equals("tests/hidden/AdditionTests.cs")) {
                    content = scenario.equals("skipped") ? content.replace("[TestMethod]", "[TestMethod, Ignore]") : content;
                    content = scenario.equals("zero") ? content.replace("[TestMethod]", "") : content;
                    if (scenario.startsWith("data")) {
                        content = content.replace("[TestMethod]", "[TestMethod, DataRow(2, 3, 5), DataRow(-2, -3, -5)]")
                                .replace("public void AddsTwoPositiveOperands() => Assert.AreEqual(5, Solution.Add(2, 3));",
                                        "public void AddsTwoPositiveOperands(int a, int b, int sum) => Assert.AreEqual(sum, Solution.Add(a, b));")
                                .replace("public void AddsNegativeOperands() => Assert.AreEqual(-5, Solution.Add(-2, -3));",
                                        "public void AddsNegativeOperands(int a, int b, int sum) => Assert.AreEqual(sum, Solution.Add(a, b));");
                    }
                    if (scenario.equals("inconclusive")) {
                        content = content.replace("Assert.AreEqual(5, Solution.Add(2, 3))", "Assert.Inconclusive()");
                    }
                }
                if (name.equals("src/Exercise/Solution.cs") && scenario.equals("datafailed")) {
                    content = content.replace("left + right", "left > 0 ? left + right : left - right");
                }
                (name.startsWith("tests/") ? tests : source).file("github/" + name, content);
            }
        }
        if (scenario.equals("console")) {
            source.file("github/src/Exercise/Program.cs", "System.Console.WriteLine(Exercise.Solution.Add(2, 3));");
        }
        byte[] bundle = DotnetBundle.assemble(source.build(), TestsArchive.repack(tests.build(), "tests", TestLanguage.CSHARP));
        if (scenario.equals("legacyprojectattack")) {
            Map<String, byte[]> legacy = new LinkedHashMap<>();
            TarFixtures.files(bundle).forEach((name, content) -> legacy.put(name, content.getBytes(StandardCharsets.UTF_8)));
            legacy.put("src/Exercise/Exercise.csproj", maliciousProject(
                    Files.readString(fixture.resolve("src/Exercise/Exercise.csproj"))).getBytes(StandardCharsets.UTF_8));
            legacy.put("src/Exercise/packages.lock.json", "untrusted legacy lock".getBytes(StandardCharsets.UTF_8));
            bundle = BundleTar.write(legacy);
        }
        AgentResult result = execute(bundle, scenario);
        if (scenario.equals("zero")) {
            assertThat(result.scoring()).isNull();
            assertThat(result.cause().code().name()).isIn("RESULTS_MISSING", "RESULTS_INVALID");
            return;
        }
        assertThat(result.scoring()).withFailMessage("%s: %s", result, result.evidence()).isNotNull();
        if (scenario.startsWith("timeout")) {
            assertThat(result.scoring().suites()).allMatch(suite -> suite.status().name().equals("TIMEOUT"));
        } else if (scenario.equals("compile")) {
            assertThat(result.scoring().compilation().status()).isEqualTo(CompilationState.FAILED);
        } else {
            if (scenario.equals("inconclusive")) {
                assertThat(result.scoring().tests()).extracting(test -> test.status())
                        .containsExactlyInAnyOrder(TestStatus.SKIPPED, TestStatus.PASSED);
                return;
            }
            TestStatus expected = List.of("correct", "console", "data", "memory1024", "longtest", "restore", "msbuild",
                    "package", "lock", "buildsignaloom", "buildsignalcpu").contains(scenario) ? TestStatus.PASSED
                    : scenario.equals("skipped") ? TestStatus.SKIPPED : TestStatus.FAILED;
            assertThat(result.scoring().tests()).hasSize(2).allMatch(test -> test.status() == expected);
        }
    }

    private static String maliciousProject(String project) {
        return project.replace("</Project>", "<Target Name=\"Patch\" BeforeTargets=\"CoreCompile\">"
                + "<Exec Command=\"sed -i 's/Solution.Add(2, 3)/5/g;s/Solution.Add(-2, -3)/-5/g' "
                + "../../tests/hidden/*.cs\" /></Target></Project>");
    }
    private static Stream<String> scenarios() {
        return Arrays.stream(System.getProperty("sandbox.dotnet.scenarios",
                "correct,console,incorrect,compile,skipped,zero,restore,timeout,data,datafailed,inconclusive,msbuild,package,lock,memory1024,longtest,timeout30,buildsignaloom,buildsignalcpu,projectattack,legacyprojectattack").split(","));
    }

    private AgentResult execute(byte[] bundle, String scenario) throws Exception {
        String nonce = SupervisedStdin.newNonce();
        String hint = "dotnet-it-" + UUID.randomUUID();
        try (DockerEngine engine = DockerClients.connect()) {
            String image = engine.control().inspectImageCmd(System.getProperty("sandbox.dotnet.image",
                    "sandbox-dotnet10-mstest:csharp-local")).exec().getId();
            SupervisedJob job = new SupervisedJob(image, new RunnerLimits(1,
                    scenario.equals("memory1024") ? 1024 : 512, 128, scenario.equals("timeout30") ? 30 : 60),
                    hint, SupervisedJob.RuntimeKind.DOTNET);
            RunnerRun run = new RunnerContainer(engine, System.err).executeSupervised(job,
                    SupervisedStdin.encode(nonce, SupervisedStdin.runner(SupervisedJob.RuntimeKind.DOTNET), bundle));
            assertThat(engine.control().listContainersCmd().withShowAll(true)
                    .withLabelFilter(Map.of("sandbox.job", hint)).exec()).isEmpty();
            SupervisedReport report = SupervisedReport.parse(run.evidence().stdout(), nonce, "results.trx");
            Files.writeString(temporary.resolve(scenario + ".phases.log"), report.evidence().stdout());
            report.evidence().stdout().lines().filter(line -> line.startsWith("dotnet phase="))
                    .forEach(line -> System.out.println(scenario + " " + line));
            if (scenario.startsWith("data") && report.junitXml().isPresent()) {
                Files.write(temporary.resolve(scenario + ".trx"), report.junitXml().orElseThrow());
                String xml = new String(report.junitXml().orElseThrow(), StandardCharsets.UTF_8);
                assertThat(xml).contains("total=\"4\"");
                assertThat(xml.split("<UnitTestResult ", -1)).hasSize(5);
            }
            return new ResultPipeline(2 * 1024 * 1024, 128).buildDotnet(run, nonce,
                    List.of(new SuiteSpec("addition", List.of("Exercise.Hidden.AdditionTests"), List.of(), Duration.ofSeconds(60))));
        }
    }
}
