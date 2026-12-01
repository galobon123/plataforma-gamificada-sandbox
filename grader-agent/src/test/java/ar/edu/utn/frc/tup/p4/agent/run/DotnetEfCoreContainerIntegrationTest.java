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
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

/**
 * Opt-in real image test of the ephemeral embedded database: EF Core on SQLite in memory behind the web runner, with
 * the offline NuGet cache of the image. Run it with {@code -Dsandbox.dotnet.integration=true} and the image built from
 * {@code images/dotnet10-mstest} (name in {@code -Dsandbox.dotnet.image}).
 */
@EnabledIfSystemProperty(named = "sandbox.dotnet.integration", matches = "true")
class DotnetEfCoreContainerIntegrationTest {

    private static final Pattern SURVIVORS = Pattern.compile("\"survivingProcesses\":(\\d+)");
    private static final String PROGRAM = "src/Exercise/Program.cs";
    private static final String TESTS = "tests/hidden/ServiceTests.cs";
    private static final String SEED_CALL = "SeedData.Apply(scope.ServiceProvider.GetRequiredService<ShopContext>());";
    private static final String SCHEMA = "db.Database.EnsureCreated();";

    /** Reads the whole catalog, expects the documented seed, then destroys it: a second attempt must not see this. */
    private static final String MUTATING_TESTS = """
            using System.Net.Http.Json;
            using System.Text.Json;
            using Microsoft.VisualStudio.TestTools.UnitTesting;
            namespace Exercise.Hidden;
            [TestClass]
            public sealed class ServiceTests
            {
                private static readonly HttpClient Client = new() { BaseAddress = new Uri(
                    Environment.GetEnvironmentVariable("TPI_BASE_URL")!), Timeout = TimeSpan.FromSeconds(10) };

                [TestMethod]
                public async Task StartsFromTheSeedThenDestroysIt()
                {
                    var before = await Client.GetFromJsonAsync<JsonElement>("/api/products");
                    Assert.AreEqual(3, before.GetArrayLength());
                    foreach (var id in new[] { 1, 2, 3 }) { await Client.DeleteAsync($"/api/products/{id}"); }
                    await Client.PostAsJsonAsync("/api/products", new { name = "Intruder", stock = 99 });
                    var after = await Client.GetFromJsonAsync<JsonElement>("/api/products");
                    Assert.AreEqual(1, after.GetArrayLength());
                    Assert.AreEqual("Intruder", after[0].GetProperty("name").GetString());
                }
            }
            """;

    /** Looks for any database file or volume the service could be using, from inside the container. */
    private static final String NO_FILE_TESTS = """
            using Microsoft.VisualStudio.TestTools.UnitTesting;
            namespace Exercise.Hidden;
            [TestClass]
            public sealed class ServiceTests
            {
                private static readonly string[] DbSuffixes = { ".db", ".sqlite", ".sqlite3", "-wal", "-shm", "-journal", "(deleted)" };

                [TestMethod]
                public void ServiceHoldsNoDatabaseFile()
                {
                    var serviceFds = 0;
                    foreach (var process in Directory.GetDirectories("/proc").Where(d => int.TryParse(Path.GetFileName(d), out _)))
                    {
                        string command;
                        try { command = File.ReadAllText(process + "/cmdline"); } catch (IOException) { continue; }
                        if (!command.Contains("Exercise.dll") || command.Contains("timeout")) { continue; }
                        foreach (var fd in Directory.GetFileSystemEntries(process + "/fd"))
                        {
                            var target = new FileInfo(fd).LinkTarget ?? "";
                            serviceFds++;
                            Console.WriteLine("service fd -> " + target);
                            // The JIT maps its code through an anonymous memfd; it is memory, not a database.
                            if (target.StartsWith("/memfd:doublemapper")) { continue; }
                            Assert.IsFalse(DbSuffixes.Any(target.EndsWith), "service holds " + target);
                        }
                    }
                    Assert.IsTrue(serviceFds > 0, "the service process was not found");
                    var stray = Directory.EnumerateFiles("/work", "*", SearchOption.AllDirectories)
                        .Where(f => DbSuffixes.Any(f.EndsWith)).ToList();
                    Assert.AreEqual(0, stray.Count, "database files: " + string.Join(",", stray));
                    var mounts = File.ReadAllText("/proc/self/mountinfo");
                    Console.WriteLine(mounts);
                    Assert.IsFalse(mounts.Contains("/volumes/"), "a docker volume is mounted");
                }
            }
            """;

    private static Stream<String> scenarios() {
        return Arrays.stream(System.getProperty("sandbox.dotnet.ef.scenarios",
                "pass,fail,compile,seedcrash,seedhang,noschema,timeout").split(","));
    }

    private static Path fixture() {
        Path root = Path.of("").toAbsolutePath();
        while (!Files.isDirectory(root.resolve("test-fixtures/fullstack-web/aspnet-efcore"))) {
            root = root.getParent();
            if (root == null) {
                throw new IllegalStateException("fixture not found");
            }
        }
        return root.resolve("test-fixtures/fullstack-web/aspnet-efcore");
    }

    private static String mutated(String scenario, String name, String content) {
        return switch (scenario) {
            case "mutate" -> name.equals(TESTS) ? MUTATING_TESTS : content;
            case "nofile" -> name.equals(TESTS) ? NO_FILE_TESTS : content;
            case "fail" -> name.equals(PROGRAM) ? content.replace("product.Stock += units", "product.Stock -= units") : content;
            case "compile" -> name.equals(PROGRAM) ? content.replace("app.Run();", "app.Run()") : content;
            // The seed violates the primary key: the process dies before it ever listens.
            case "seedcrash" -> name.equals(PROGRAM) ? content.replace("Id = 3, Name", "Id = 1, Name") : content;
            // The seed never returns: nothing listens, so readiness can never be answered.
            case "seedhang" -> name.equals(PROGRAM) ? content.replace(SCHEMA, "Thread.Sleep(Timeout.Infinite);") : content;
            // The schema is missing and the failure is swallowed: the server listens but /health cannot reach the table.
            case "noschema" -> name.equals(PROGRAM)
                    ? content.replace(SCHEMA, "").replace(SEED_CALL, "try { " + SEED_CALL + " } catch (Exception) { }")
                    : content;
            case "timeout" -> name.equals(TESTS)
                    ? content.replace("using var response = await Client.GetAsync(\"/health\");",
                    "await Task.Delay(60000); using var response = await Client.GetAsync(\"/health\");") : content;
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

    /** One attempt: a fresh container for the scenario, with the checks every terminal path must pass. */
    private static AgentResult attempt(String scenario) throws Exception {
        String nonce = SupervisedStdin.newNonce();
        String hint = "dotnet-ef-it-" + UUID.randomUUID();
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
                    .withLabelFilter(Map.of("sandbox.job", hint)).exec()).as("container removed").isEmpty();
            SupervisedReport report = SupervisedReport.parse(run.evidence().stdout(), nonce, "results.trx");
            System.out.println(scenario + " evidence:\n" + report.evidence().stdout());
            Matcher survivors = SURVIVORS.matcher(run.evidence().stdout());
            assertThat(survivors.find()).isTrue();
            assertThat(survivors.group(1)).as("surviving processes").isEqualTo("0");
            return new ResultPipeline(2 * 1024 * 1024, 128).buildDotnet(run, nonce,
                    List.of(new SuiteSpec("api", List.of("Exercise.Hidden.ServiceTests"), List.of(),
                            Duration.ofSeconds(60))), true);
        }
    }

    private static void assertAllPassed(AgentResult result, int tests) {
        assertThat(result.scoring()).withFailMessage("%s: %s", result, result.evidence()).isNotNull();
        assertThat(result.scoring().tests()).withFailMessage("%s", result.evidence()).hasSize(tests)
                .allMatch(test -> test.status() == TestStatus.PASSED);
    }

    @ParameterizedTest
    @MethodSource("scenarios")
    void everyTerminalPathLeavesNoProcessAndNoContainer(String scenario) throws Exception {
        AgentResult result = attempt(scenario);

        assertThat(result.scoring()).withFailMessage("%s: %s", result, result.evidence()).isNotNull();
        switch (scenario) {
            case "compile" -> assertThat(result.scoring().compilation().status()).isEqualTo(CompilationState.FAILED);
            case "seedcrash" -> assertThat(result.scoring().compilation().reason()).contains("exited before it was ready");
            case "seedhang", "noschema", "timeout" -> assertThat(result.scoring().suites())
                    .allMatch(suite -> suite.status().name().equals("TIMEOUT"));
            case "fail" -> assertThat(result.scoring().tests()).extracting(test -> test.status())
                    .containsOnlyOnce(TestStatus.FAILED);
            default -> assertAllPassed(result, 5);
        }
    }

    @Test
    void consecutiveAttemptsNeverShareDataAndAlwaysStartFromTheSeed() throws Exception {
        assertAllPassed(attempt("mutate"), 1);
        // Attempt 2 is the plain fixture: its tests require the exact seed, so any leftover of attempt 1 fails it.
        assertAllPassed(attempt("pass"), 5);
        // A rerun of the destructive attempt starts from the same seed again.
        assertAllPassed(attempt("mutate"), 1);
    }

    @Test
    void theServiceUsesNoDatabaseFileAndNoVolume() throws Exception {
        assertAllPassed(attempt("nofile"), 1);
    }
}
