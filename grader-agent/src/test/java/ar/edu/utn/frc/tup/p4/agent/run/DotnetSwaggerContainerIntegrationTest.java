package ar.edu.utn.frc.tup.p4.agent.run;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.p4.agent.ResultPipeline;
import ar.edu.utn.frc.tup.p4.agent.result.AgentResult;
import ar.edu.utn.frc.tup.p4.agent.result.TestStatus;
import ar.edu.utn.frc.tup.p4.runner.suites.SuiteSpec;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;

/**
 * Opt-in real image test of a service whose documentation UI is real: the trusted project brings
 * {@code Microsoft.AspNetCore.OpenApi} and {@code Swashbuckle.AspNetCore.SwaggerUI}, the bundle brings the static
 * {@code wwwroot/swagger/index.html} the student ships, and the hidden tests read all three over loopback.
 *
 * <p>Run it with {@code -Dsandbox.dotnet.integration=true} and the image built from {@code images/dotnet10-mstest}
 * (name in {@code -Dsandbox.dotnet.image}). It is the only check that proves the document, the packaged UI and the
 * static files reach the container together: the bundle unit tests and the project contract test cannot build.
 */
@EnabledIfSystemProperty(named = "sandbox.dotnet.integration", matches = "true")
class DotnetSwaggerContainerIntegrationTest {

    private static final Pattern SURVIVORS = Pattern.compile("\"survivingProcesses\":(\\d+)");
    private static final String SUITE = "Exercise.Hidden.SwaggerTests";

    /** Document generation from the image project, the packaged UI on /docs and the student's own static page. */
    private static final String PROGRAM = """
            var builder = WebApplication.CreateBuilder(args);
            builder.Services.AddOpenApi();
            var app = builder.Build();

            app.MapGet("/health", () => Results.Ok(new { status = "UP" }));
            app.MapOpenApi();
            app.UseSwaggerUI(options =>
            {
                options.RoutePrefix = "docs";
                options.SwaggerEndpoint("/openapi/v1.json", "Exercise API v1");
            });
            app.UseStaticFiles();
            app.Run();
            """;

    /** The static page the student ships in wwwroot; the marker proves it is this file and not the packaged UI. */
    private static final String STATIC_PAGE = """
            <!doctype html><html><body><h1>STATIC-WWWROOT-SWAGGER-UI</h1></body></html>
            """;

    /** Reads the three paths and fails with the observed status, so a missing piece is named in the evidence. */
    private static final String TESTS = """
            using System.Net;
            using Microsoft.VisualStudio.TestTools.UnitTesting;
            namespace Exercise.Hidden;

            [TestClass]
            public sealed class SwaggerTests
            {
                private static readonly HttpClient Client = new() { BaseAddress = new Uri(
                    Environment.GetEnvironmentVariable("TPI_BASE_URL")!), Timeout = TimeSpan.FromSeconds(10) };

                private static async Task<string> Body(string path)
                {
                    using var response = await Client.GetAsync(path);
                    Assert.AreEqual(HttpStatusCode.OK, response.StatusCode, path + " answered " + (int) response.StatusCode);
                    return await response.Content.ReadAsStringAsync();
                }

                [TestMethod]
                public async Task ServiceIsReady() => await Body("/health");

                [TestMethod]
                public async Task TheOpenApiDocumentIsGenerated()
                {
                    var document = await Body("/openapi/v1.json");
                    StringAssert.Contains(document, "\\"openapi\\"", "not an OpenAPI document: " + document);
                    StringAssert.Contains(document, "\\"/health\\"", "the document does not describe /health");
                }

                [TestMethod]
                public async Task TheStudentStaticPageTravelsInTheBundle()
                {
                    var page = await Body("/swagger/index.html");
                    StringAssert.Contains(page, "STATIC-WWWROOT-SWAGGER-UI", "served: " + page);
                }

                [TestMethod]
                public async Task ThePackagedSwaggerUiIsServed()
                {
                    var page = await Body("/docs/index.html");
                    StringAssert.Contains(page, "swagger", "served: " + page);
                    await Body("/docs/swagger-ui.css");
                }
            }
            """;

    /** The trusted hidden project of the fixture supplies the test packages the image already caches. */
    private static Path hidden() {
        Path root = Path.of("").toAbsolutePath();
        while (!Files.isDirectory(root.resolve("test-fixtures/fullstack-web/aspnet/tests/hidden"))) {
            root = root.getParent();
            if (root == null) {
                throw new IllegalStateException("fixture not found");
            }
        }
        return root.resolve("test-fixtures/fullstack-web/aspnet/tests/hidden");
    }

    private static byte[] bundle() throws Exception {
        Path hidden = hidden();
        TarFixtures.Builder source = new TarFixtures.Builder()
                .file("github/src/Exercise/Program.cs", PROGRAM)
                .file("github/src/Exercise/wwwroot/swagger/index.html", STATIC_PAGE);
        TarFixtures.Builder tests = new TarFixtures.Builder()
                .file("github/tests/hidden/HiddenTests.csproj",
                        Files.readString(hidden.resolve("HiddenTests.csproj"), StandardCharsets.UTF_8))
                .file("github/tests/hidden/packages.lock.json",
                        Files.readString(hidden.resolve("packages.lock.json"), StandardCharsets.UTF_8))
                .file("github/tests/hidden/SwaggerTests.cs", TESTS);
        return DotnetBundle.assembleWeb(source.build(),
                TestsArchive.repack(tests.build(), "tests", TestLanguage.CSHARP));
    }

    @Test
    void aServiceWithRealSwaggerUiAndItsStaticFilesIsGraded() throws Exception {
        String nonce = SupervisedStdin.newNonce();
        String hint = "dotnet-swagger-it-" + UUID.randomUUID();
        try (DockerEngine engine = DockerClients.connect()) {
            String image = engine.control().inspectImageCmd(System.getProperty("sandbox.dotnet.image",
                    "sandbox-dotnet10-mstest:swagger-local")).exec().getId();
            SupervisedJob job = new SupervisedJob(image, new RunnerLimits(1, 512, 128, 60), hint,
                    SupervisedJob.RuntimeKind.DOTNET_WEB);
            RunnerRun run = new RunnerContainer(engine, System.err).executeSupervised(job,
                    SupervisedStdin.encode(nonce, SupervisedStdin.runner(SupervisedJob.RuntimeKind.DOTNET_WEB),
                            bundle()));
            assertThat(engine.control().listContainersCmd().withShowAll(true)
                    .withLabelFilter(Map.of("sandbox.job", hint)).exec()).as("container removed").isEmpty();
            SupervisedReport report = SupervisedReport.parse(run.evidence().stdout(), nonce, "results.trx");
            System.out.println("swagger evidence:\n" + report.evidence().stdout());
            Matcher survivors = SURVIVORS.matcher(run.evidence().stdout());
            assertThat(survivors.find()).as("surviving processes line").isTrue();
            assertThat(survivors.group(1)).as("surviving processes").isEqualTo("0");

            AgentResult result = new ResultPipeline(2 * 1024 * 1024, 128).buildDotnet(run, nonce,
                    List.of(new SuiteSpec("api", List.of(SUITE), List.of(), Duration.ofSeconds(60))));
            assertThat(result.scoring()).withFailMessage("%s: %s", result, result.evidence()).isNotNull();
            assertThat(result.scoring().tests()).withFailMessage("%s", result.evidence()).hasSize(4)
                    .allMatch(test -> test.status() == TestStatus.PASSED);
        }
    }
}
