package ar.edu.utn.frc.tup.p4.agent.run;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.json.JsonMapper;

/** The .NET runner script, the image and the shared fixtures must keep agreeing with each other. */
class DotnetImageConsistencyTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final Path IMAGES = fromModuleOrRepoRoot(Path.of("..", "images"), Path.of("images"));
    private static final Path RESTORE = IMAGES.resolve("dotnet10-mstest").resolve("restore");
    // The service project of the web runner has no shared fixture: it is the image's own contract.
    private static final Path WEB = RESTORE.resolve("web");
    private static final Path SPEC = fromModuleOrRepoRoot(
            Path.of("src", "main", "java", "ar", "edu", "utn", "frc", "tup", "p4", "agent", "run", "SupervisedSpec.java"),
            Path.of("grader-agent", "src", "main", "java", "ar", "edu", "utn", "frc", "tup", "p4", "agent", "run", "SupervisedSpec.java"));
    // Each runtime's budget variable name lives in its Budget("SANDBOX_...", ...) literal, not in SupervisedSpec
    // itself: it builds the "NAME=value" pair at runtime from job.kind().budgetVariable().
    private static final Path RUNTIME_KIND = fromModuleOrRepoRoot(
            Path.of("src", "main", "java", "ar", "edu", "utn", "frc", "tup", "p4", "agent", "run", "SupervisedJob.java"),
            Path.of("grader-agent", "src", "main", "java", "ar", "edu", "utn", "frc", "tup", "p4", "agent", "run", "SupervisedJob.java"));
    private static final Path FIXTURE = fromModuleOrRepoRoot(
            Path.of("..", "test-fixtures", "csharp"), Path.of("test-fixtures", "csharp"));
    private static final Pattern SANDBOX_VARIABLE = Pattern.compile("\\$\\{?(SANDBOX_[A-Z_]+)");
    private static final Pattern EXPORTED = Pattern.compile("(?m)^export (SANDBOX_[A-Z_]+)=");
    private static final Pattern SPEC_ENV = Pattern.compile("\"(SANDBOX_[A-Z_]+)=");
    private static final Pattern BUDGET_VARIABLE = Pattern.compile("new Budget\\(\"(SANDBOX_[A-Z_]+)\"");
    // `phase <name> <timeout_code> ...` passes its code as a positional arg to the phase() helper,
    // which does `exit "$timeout_code"` internally; a literal `exit N` never appears in the script
    // for those codes, so both call shapes have to be matched.
    private static final Pattern EXIT = Pattern.compile("(?:\\bexit |\\bphase \\w+ )(\\d+)");
    private static final Pattern SDK_CHECK = Pattern.compile("test \"\\$\\(dotnet --version\\)\" = (\\S+)");
    private static final Pattern PACKAGE_REFERENCE = Pattern.compile(
            "<PackageReference\\s+Include=\"([^\"]+)\"\\s+Version=\"([^\"]+)\"\\s*/>");
    /** Direct packages of the trusted service project of the web runner, and the version the lock must resolve. */
    private static final Map<String, String> WEB_PACKAGES = Map.of(
            "Microsoft.EntityFrameworkCore.Sqlite", "10.0.12",
            "Microsoft.AspNetCore.OpenApi", "10.0.12",
            "Swashbuckle.AspNetCore.SwaggerUI", "10.3.1");

    /** Resolves relative to the module (when the working dir is grader-agent/) or the repo root. */
    private static Path fromModuleOrRepoRoot(final Path fromModule, final Path fromRepoRoot) {
        return Files.exists(fromModule) ? fromModule : fromRepoRoot;
    }

    private static String runner() throws RunException {
        return new String(SupervisedStdin.runner(SupervisedJob.RuntimeKind.DOTNET), StandardCharsets.UTF_8);
    }

    private static String read(Path path) throws IOException {
        return Files.readString(path, StandardCharsets.UTF_8);
    }

    @Test
    void theRunnerScriptIsABashScriptWithUnixLineEndings() throws RunException {
        assertThat(runner()).startsWith("#!/usr/bin/env bash\n").doesNotContain("\r");
    }

    @Test
    void theRunnerOnlyReadsVariablesThatTheSupervisorOrTheSpecProvide() throws IOException, RunException {
        Set<String> exported = matches(EXPORTED, read(IMAGES.resolve("common").resolve("supervisor.sh")));
        exported.addAll(matches(SPEC_ENV, read(SPEC)));
        exported.addAll(matches(BUDGET_VARIABLE, read(RUNTIME_KIND)));

        assertThat(matches(SANDBOX_VARIABLE, runner())).isNotEmpty().isSubsetOf(exported);
    }

    @Test
    void everyFailureExitOfTheRunnerIsOneTheSupervisorClassifies() throws IOException, RunException {
        String supervisor = read(IMAGES.resolve("common").resolve("supervisor.sh"));

        for (String code : matches(EXIT, runner())) {
            if (!"0".equals(code) && !"70".equals(code)) {
                assertThat(supervisor).as("supervisor branch for runner exit %s", code)
                        .contains("\"$L2_RAW_STATUS\" -eq " + code + " ]");
            }
        }
        assertThat(matches(EXIT, runner())).isSubsetOf("0", "42", "43", "44", "45", "70");
    }

    @Test
    void theRunnerWritesTheReportTheAgentReads() throws RunException {
        assertThat(runner()).contains("LogFileName=results.trx").contains("--results-directory \"$SANDBOX_REPORTS\"");
    }

    @Test
    void theRunnerUsesTheConfigurationTheImageCopiesToLibs() throws IOException, RunException {
        String dockerfile = read(IMAGES.resolve("dotnet10-mstest").resolve("Dockerfile"));

        assertThat(runner()).contains("\"$SANDBOX_LIBS/global.json\"").contains("\"$SANDBOX_LIBS/NuGet.Config\"")
                .contains("NUGET_PACKAGES=\"$SANDBOX_LIBS/nuget\"");
        assertThat(dockerfile).contains("COPY dotnet10-mstest/NuGet.Config dotnet10-mstest/restore/global.json /libs/")
                .contains("NUGET_PACKAGES=/libs/nuget dotnet restore");
    }

    @ParameterizedTest
    @ValueSource(strings = {"global.json", "NuGet.Config", "src/Exercise/Exercise.csproj",
        "src/Exercise/packages.lock.json", "tests/hidden/HiddenTests.csproj", "tests/hidden/packages.lock.json"})
    void theImageRestoresExactlyTheProjectsOfTheFixture(String file) throws IOException {
        assertThat(withoutConsoleSwitch(lf(read(RESTORE.resolve(file))))).as(file)
                .isEqualTo(withoutConsoleSwitch(lf(read(FIXTURE.resolve(file)))));
    }

    @Test
    void theVisibleFixtureUsesTheSameLockAsTheHiddenProject() throws IOException {
        assertThat(lf(read(FIXTURE.resolve("visible").resolve("packages.lock.json"))))
                .isEqualTo(lf(read(FIXTURE.resolve("tests").resolve("hidden").resolve("packages.lock.json"))));
    }

    @Test
    void theSdkPinnedByGlobalJsonIsTheOneTheImageChecks() throws IOException {
        String pinned = JSON.readTree(RESTORE.resolve("global.json").toFile())
                .path("sdk").path("version").asText();
        Matcher check = SDK_CHECK.matcher(read(IMAGES.resolve("dotnet10-mstest").resolve("Dockerfile")));

        assertThat(check.find()).isTrue();
        assertThat(check.group(1)).isEqualTo(pinned).isNotBlank();
    }

    @Test
    void theProfileToolVersionNamesThePinnedSdkAndMstest() throws IOException {
        String pinned = JSON.readTree(RESTORE.resolve("global.json").toFile())
                .path("sdk").path("version").asText();
        Matcher mstest = Pattern.compile("Include=\"MSTest.TestFramework\" Version=\"([^\"]+)\"")
                .matcher(read(RESTORE.resolve("tests").resolve("hidden").resolve("HiddenTests.csproj")));

        assertThat(mstest.find()).isTrue();
        assertThat(read(IMAGES.resolve("dotnet10-mstest").resolve("profile.template.json")))
                .containsPattern("\"tool_version\"\\s*:\\s*\"" + Pattern.quote(pinned + "/MSTest" + mstest.group(1)) + "\"");
    }

    @Test
    void theWebServiceProjectDeclaresTheDatabaseTheDocumentAndTheUiPackages() throws IOException {
        String project = read(WEB.resolve("Exercise.csproj"));
        Map<String, String> declared = new LinkedHashMap<>();
        Matcher matcher = PACKAGE_REFERENCE.matcher(project);
        while (matcher.find()) {
            declared.put(matcher.group(1), matcher.group(2));
        }

        assertThat(project).contains("Sdk=\"Microsoft.NET.Sdk.Web\"")
                .contains("<TargetFramework>net10.0</TargetFramework>")
                .contains("<RestorePackagesWithLockFile>true</RestorePackagesWithLockFile>");
        assertThat(declared).containsExactlyInAnyOrderEntriesOf(WEB_PACKAGES);
    }

    @Test
    void theWebLockResolvesEveryDeclaredPackageOffline() throws IOException {
        String lock = read(WEB.resolve("packages.lock.json")).replaceAll("\\R\\s*", "");

        assertThat(lock).contains("\"net10.0\": {");
        WEB_PACKAGES.forEach((id, version) -> assertThat(lock)
                .as("%s is a direct package of the offline cache", id)
                .contains("\"" + id + "\": {\"type\": \"Direct\",\"requested\": \"[" + version + ", )\","
                        + "\"resolved\": \"" + version + "\""));
        // AddOpenApi needs Microsoft.OpenApi; an offline locked restore has nothing to resolve without it.
        assertThat(lock).contains("\"Microsoft.OpenApi\": {");
    }

    @Test
    void theWebProjectCopiesWwwRootBecauseTheRunnerBuildsWithAnOutputFolder() throws IOException {
        // runner-web.sh builds with -o and starts the dll from that folder, where the content root is: the Web SDK
        // copies wwwroot only on publish, so without this every static file answers 404.
        assertThat(read(WEB.resolve("Exercise.csproj")))
                .contains("<Content Update=\"wwwroot/**\" CopyToOutputDirectory=\"PreserveNewest\" />");
    }

    @Test
    void theImageRestoresTheWebProjectInLockedModeAndShipsItToTheRunner() throws IOException {
        assertThat(read(IMAGES.resolve("dotnet10-mstest").resolve("Dockerfile")))
                .contains("dotnet restore web/Exercise.csproj").contains("--locked-mode --configfile NuGet.Config")
                .contains("COPY dotnet10-mstest/restore/web/Exercise.csproj /libs/WebExercise.csproj")
                .contains("COPY dotnet10-mstest/restore/web/packages.lock.json /libs/WebExercise.packages.lock.json");
    }

    @Test
    void theBaseImageIsPinnedByDigest() throws IOException {
        assertThat(read(IMAGES.resolve("dotnet10-mstest").resolve("Dockerfile")))
                .containsPattern("(?m)^ARG BASE_IMAGE=[^\\s@]+@sha256:[0-9a-f]{64}$");
    }

    @ParameterizedTest
    @ValueSource(strings = {"dotnet10-mstest", "node22-vitest"})
    void theBuildContextWhitelistAdmitsEveryCopySource(String image) throws IOException {
        Set<String> admitted = new TreeSet<>();
        for (String line : read(IMAGES.resolve(".dockerignore")).lines().toList()) {
            if (line.startsWith("!")) {
                admitted.add(line.substring(1).trim());
            }
        }

        List<String> sources = copySources(read(IMAGES.resolve(image).resolve("Dockerfile")));

        assertThat(sources).isNotEmpty();
        for (String source : sources) {
            assertThat(files(source)).as("files of COPY %s", source).isNotEmpty().allSatisfy(file ->
                    assertThat(admitted).as("images/.dockerignore admits %s", file).contains(file));
        }
    }

    private static List<String> copySources(String dockerfile) {
        List<String> sources = new ArrayList<>();
        for (String line : dockerfile.lines().toList()) {
            if (line.startsWith("COPY ")) {
                List<String> parts = Arrays.stream(line.substring("COPY ".length()).trim().split("\\s+"))
                        .filter(part -> !part.startsWith("--")).toList();
                sources.addAll(parts.subList(0, parts.size() - 1));
            }
        }
        return sources;
    }

    private static List<String> files(String source) throws IOException {
        Path path = IMAGES.resolve(source);
        if (!Files.isDirectory(path)) {
            return Files.isRegularFile(path) ? List.of(source) : List.of();
        }
        try (Stream<Path> walk = Files.walk(path)) {
            return walk.filter(Files::isRegularFile)
                    .map(file -> IMAGES.relativize(file).toString().replace('\\', '/')).sorted().toList();
        }
    }

    private static Set<String> matches(Pattern pattern, String text) {
        Set<String> found = new TreeSet<>();
        Matcher matcher = pattern.matcher(text);
        while (matcher.find()) {
            found.add(matcher.group(1));
        }
        return found;
    }

    private static String lf(String text) {
        return text.replace("\r\n", "\n");
    }

    /** The image's restore project may also build a console exercise; the fixture project does not. */
    private static String withoutConsoleSwitch(String text) {
        return text.lines().filter(line -> !line.contains("<OutputType Condition=")).collect(Collectors.joining("\n"));
    }
}
