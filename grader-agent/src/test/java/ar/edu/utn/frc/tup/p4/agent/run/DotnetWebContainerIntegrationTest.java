package ar.edu.utn.frc.tup.p4.agent.run;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.p4.agent.ResultPipeline;
import ar.edu.utn.frc.tup.p4.agent.result.AgentResult;
import ar.edu.utn.frc.tup.p4.agent.result.CompilationState;
import ar.edu.utn.frc.tup.p4.agent.result.TestStatus;
import ar.edu.utn.frc.tup.p4.runner.suites.SuiteSpec;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

/**
 * Opt-in real image test of the web service lifecycle: production bundle, {@code runner-web.sh}, the closed network and
 * the agent result pipeline. Run it with {@code -Dsandbox.dotnet.integration=true} and the image built from
 * {@code images/dotnet10-mstest} (name in {@code -Dsandbox.dotnet.image}).
 */
@EnabledIfSystemProperty(named = "sandbox.dotnet.integration", matches = "true")
class DotnetWebContainerIntegrationTest {

    private static final Pattern SURVIVORS = Pattern.compile("\"survivingProcesses\":(\\d+)");
    private static final String PROGRAM = "src/Exercise/Program.cs";
    private static final String TESTS = "tests/hidden/ServiceTests.cs";

    private static Stream<String> scenarios() {
        return Arrays.stream(System.getProperty("sandbox.dotnet.web.scenarios",
                "pass,fail,compile,neverready,crash,zero,timeout,orphan,logflood").split(","));
    }

    private static Path fixture() {
        Path root = Path.of("").toAbsolutePath();
        while (!Files.isDirectory(root.resolve("test-fixtures/fullstack-web/aspnet"))) {
            root = root.getParent();
            if (root == null) {
                throw new IllegalStateException("fixture not found");
            }
        }
        return root.resolve("test-fixtures/fullstack-web/aspnet");
    }

    private static String mutated(String scenario, String name, String content) {
        return switch (scenario) {
            case "fail" -> name.equals(PROGRAM) ? content.replace("left + right", "left - right") : content;
            case "compile" -> name.equals(PROGRAM) ? content.replace("app.Run();", "app.Run()") : content;
            case "neverready" -> name.equals(PROGRAM) ? content.replace("\"/health\"", "\"/healthz\"") : content;
            case "crash" -> name.equals(PROGRAM)
                    ? content.replace("var app = builder.Build();",
                    "var app = builder.Build();\nif (args.Length >= 0) { throw new InvalidOperationException(\"boom\"); }")
                    : content;
            case "zero" -> name.equals(TESTS) ? content.replace("[TestMethod]", "") : content;
            case "timeout" -> name.equals(TESTS)
                    ? content.replace("using var response = await Client.GetAsync($\"/api/sum",
                    "await Task.Delay(60000); using var response = await Client.GetAsync($\"/api/sum") : content;
            // A child that outlives the service: only the process group kill and the sweep can end it.
            case "orphan" -> name.equals(PROGRAM) ? "System.Diagnostics.Process.Start(\"sleep\", \"1000\");\n" + content : content;
            // A service that prints far more than the log cap while staying healthy.
            case "logflood" -> name.equals(PROGRAM)
                    ? "for (var i = 0; i < 30000; i++) { Console.WriteLine(new string((char) 120, 1000)); }\n" + content
                    : content;
            default -> content;
        };
    }

    private static byte[] bundle(String scenario) throws Exception {
        Path fixture = fixture();
        TarFixtures.Builder source = new TarFixtures.Builder();
        TarFixtures.Builder tests = new TarFixtures.Builder();
        try (var paths = Files.walk(fixture)) {
            for (Path file : paths.filter(Files::isRegularFile).toList()) {
                String name = fixture.relativize(file).toString().replace('\\', '/');
                String content = mutated(scenario, name, Files.readString(file));
                (name.startsWith("tests/") ? tests : source).file("github/" + name, content);
            }
        }
        return DotnetBundle.assembleWeb(source.build(),
                TestsArchive.repack(tests.build(), "tests", TestLanguage.CSHARP));
    }

    @ParameterizedTest
    @MethodSource("scenarios")
    void gradesAServiceInsideOneClosedContainer(String scenario) throws Exception {
        String nonce = SupervisedStdin.newNonce();
        String hint = "dotnet-web-it-" + UUID.randomUUID();
        try (DockerEngine engine = DockerClients.connect()) {
            String image = engine.control().inspectImageCmd(System.getProperty("sandbox.dotnet.image",
                    "sandbox-dotnet10-mstest:efcore-local")).exec().getId();
            SupervisedJob job = new SupervisedJob(image, new RunnerLimits(1, 512, 128, 60), hint,
                    SupervisedJob.RuntimeKind.DOTNET_WEB);
            long started = System.nanoTime();
            RunnerRun run = new RunnerContainer(engine, System.err).executeSupervised(job,
                    SupervisedStdin.encode(nonce, SupervisedStdin.runner(SupervisedJob.RuntimeKind.DOTNET_WEB),
                            bundle(scenario)));
            System.out.println(scenario + " container_seconds=" + Duration.ofNanos(System.nanoTime() - started).toSeconds());
            assertThat(engine.control().listContainersCmd().withShowAll(true)
                    .withLabelFilter(Map.of("sandbox.job", hint)).exec()).isEmpty();
            SupervisedReport report = SupervisedReport.parse(run.evidence().stdout(), nonce, "results.trx");
            System.out.println(scenario + " evidence:\n" + report.evidence().stdout());
            Matcher survivors = SURVIVORS.matcher(run.evidence().stdout());
            assertThat(survivors.find()).isTrue();
            assertThat(survivors.group(1)).as("surviving processes").isEqualTo("0");
            assertOutcome(scenario, new ResultPipeline(2 * 1024 * 1024, 128).buildDotnet(run, nonce,
                    List.of(new SuiteSpec("api", List.of("Exercise.Hidden.ServiceTests"), List.of(),
                            Duration.ofSeconds(60)))));
        }
    }

    private static void assertOutcome(String scenario, AgentResult result) {
        if (scenario.equals("zero")) {
            assertThat(result.scoring()).isNull();
            assertThat(result.cause().code().name()).isIn("RESULTS_MISSING", "RESULTS_INVALID");
            return;
        }
        assertThat(result.scoring()).withFailMessage("%s: %s", result, result.evidence()).isNotNull();
        switch (scenario) {
            case "compile" -> assertThat(result.scoring().compilation().status()).isEqualTo(CompilationState.FAILED);
            case "crash" -> assertThat(result.scoring().compilation().reason()).contains("exited before it was ready");
            case "neverready", "timeout" -> assertThat(result.scoring().suites())
                    .allMatch(suite -> suite.status().name().equals("TIMEOUT"));
            case "fail" -> assertThat(result.scoring().tests()).extracting(test -> test.status())
                    .containsExactlyInAnyOrder(TestStatus.PASSED, TestStatus.FAILED, TestStatus.FAILED);
            case "logflood" -> {
                assertThat(result.scoring().tests()).hasSize(3).allMatch(test -> test.status() == TestStatus.PASSED);
                Matcher size = Pattern.compile("service log bytes=(\\d+)").matcher(result.evidence().stdout());
                assertThat(size.find()).as("service log size line").isTrue();
                assertThat(Long.parseLong(size.group(1))).isPositive().isLessThanOrEqualTo(1024L * 1024);
            }
            default -> assertThat(result.scoring().tests()).hasSize(3).allMatch(test -> test.status() == TestStatus.PASSED);
        }
    }
}
