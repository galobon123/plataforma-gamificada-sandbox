package ar.edu.utn.frc.tup.p4.agent;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.p4.agent.manifest.ManifestParser;
import ar.edu.utn.frc.tup.p4.agent.manifest.RunnerKind;
import ar.edu.utn.frc.tup.p4.agent.run.RunException;
import ar.edu.utn.frc.tup.p4.agent.run.SupervisedJob.RuntimeKind;
import ar.edu.utn.frc.tup.p4.agent.run.SupervisedStdin;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/**
 * The contract every supervised runtime meets. A new language makes these tests fail until its manifest kind, its
 * container facts, its image, its runner script and its result builder are all in place.
 */
class SupervisedRuntimeConformanceTest {

    /** The repository root, seen from the module folder Maven runs the tests in. */
    private static final Path REPO = Path.of("..");
    /** The api declares the manifest kinds with these constants: {@code NAME("wire")}. */
    private static final Pattern API_KIND = Pattern.compile("^\\s+[A-Z][A-Z0-9_]*\\(\"([^\"]+)\"\\)[,;]",
            Pattern.MULTILINE);
    private static final String MANIFEST = """
            {
              "schema_version": 1,
              "job_id": "42",
              "runner": {
                "image": "ghcr.io/org/runner@sha256:%s",
                "kind": "%s",
                "limits": {"cpus": 1, "memory_mb": 512, "pids": 128, "timeout_sec": 60, "max_result_bytes": 1048576}
              },
              "material": {"source": "/grading-jobs/42/source.tar", "tests": "/grading-jobs/42/tests.tar",
                           "tests_path": "tests"},
              "overlay": "TESTS_OVERRIDE_SOURCE",
              "suites": [{"id": "basics", "classes": ["sample.test.js"], "timeout_seconds": 30}],
              "result": "/grading-jobs/42/result"
            }
            """;

    @Test
    void everyKindOfTheManifestIsTheJavaRunnerOrExactlyOneSupervisedRuntime() {
        for (RunnerKind kind : RunnerKind.values()) {
            if (kind == RunnerKind.JUNIT) {
                assertThat(SupervisedRuntime.of(kind)).as("the Java runner is not supervised").isEmpty();
            } else {
                assertThat(Arrays.stream(SupervisedRuntime.values()).filter(runtime -> runtime.runnerKind() == kind))
                        .as("runtimes of %s", kind).hasSize(1);
            }
        }
        assertThat(Arrays.stream(SupervisedRuntime.values()).map(SupervisedRuntime::runtimeKind))
                .containsExactlyInAnyOrder(RuntimeKind.values());
    }

    @Test
    void theManifestKindsAreTheOnesTheApiWrites() throws IOException {
        Path api = REPO.resolve("api/src/main/java/ar/edu/utn/frc/tup/p4/grading/domain/manifest/RunnerKind.java");
        Matcher wires = API_KIND.matcher(Files.readString(api, StandardCharsets.UTF_8));
        Set<String> written = wires.results().map(match -> match.group(1)).collect(Collectors.toSet());

        // The modules do not depend on each other, so the shared wire names are compared as text.
        assertThat(Arrays.stream(RunnerKind.values()).map(RunnerKind::wire)).containsExactlyInAnyOrderElementsOf(written);
    }

    @ParameterizedTest
    @EnumSource(SupervisedRuntime.class)
    void theKindRoundTripsThroughTheManifestParser(SupervisedRuntime runtime) throws Exception {
        byte[] manifest = MANIFEST.formatted("a".repeat(64), runtime.runnerKind().wire())
                .getBytes(StandardCharsets.UTF_8);

        assertThat(ManifestParser.parse(manifest, "42").runner().kind()).isEqualTo(runtime.runnerKind());
        assertThat(SupervisedRuntime.of(runtime.runnerKind())).contains(runtime);
    }

    @ParameterizedTest
    @EnumSource(RuntimeKind.class)
    void theDescriptorIsComplete(RuntimeKind kind) {
        assertThat(kind.label()).isNotBlank();
        assertThat(kind.imageFolder()).matches("[a-z0-9]+(-[a-z0-9]+)*");
        assertThat(kind.reportName()).matches("[A-Za-z0-9_-]+\\.[a-z]+");
        assertThat(kind.fileBytes()).isPositive();
        assertThat(kind.testLanguage()).isNotNull();
        if (kind.budgetVariable() != null) {
            assertThat(kind.budgetVariable()).matches("SANDBOX_[A-Z0-9_]+_SECONDS");
            // The supervisor kills the script at 55 s; the budget leaves it room to package the report.
            assertThat(kind.maxBudgetSeconds()).isBetween(1, 54);
        }
        // Everything that reaches the bundle is readable by the student: the grading config never does.
        assertThat(kind.testLanguage().keeps("grading.yml")).isFalse();
        assertThat(kind.testLanguage().keeps("hidden/grading.yml")).isFalse();
    }

    // Both brakes are package-private in run.RunnerSpec/run.SupervisedSpec, so the literals are repeated here on
    // purpose: pinning them independently is what catches one of the two sides drifting.
    /** 32 MiB: the fsize brake of a runtime whose own artifacts stay small (Vitest). */
    private static final long SMALL_FILE_BYTES = 33_554_432L;
    /** 64 MiB: the fsize brake of a runtime that writes a build tree (Roslyn, or Maven/Boot/H2 for Spring). */
    private static final long LARGE_FILE_BYTES = 67_108_864L;
    /** 20 s: the plain CPU brake shared by Vitest and .NET. */
    private static final long PLAIN_CPU_SECONDS = 20L;
    /** 50 s: Spring's own CPU brake, measured against a booted Boot/JPA suite. */
    private static final long SPRING_CPU_SECONDS = 50L;

    // Vitest writes small JS artifacts; the other runtimes write a build tree (Roslyn, Maven/Boot/H2) that can run
    // past 32 MiB, so they share the larger .NET budget. A silent per-runtime drift here (someone narrowing a
    // runtime's fsize or CPU brake while chasing another default) is exactly what broke Spring once: the field was
    // only checked for being positive, so the regression compiled and passed everything else.
    @ParameterizedTest
    @EnumSource(RuntimeKind.class)
    void theFileAndCpuBrakesAreTheOnesPinnedPerRuntime(RuntimeKind kind) {
        switch (kind) {
            case VITEST -> assertThat(kind.fileBytes()).isEqualTo(SMALL_FILE_BYTES);
            case DOTNET, DOTNET_WEB, SPRING -> assertThat(kind.fileBytes()).isEqualTo(LARGE_FILE_BYTES);
            default -> throw new AssertionError("add this runtime's pinned fsize above: " + kind);
        }
        switch (kind) {
            case VITEST, DOTNET, DOTNET_WEB -> assertThat(kind.cpuSeconds()).isEqualTo(PLAIN_CPU_SECONDS);
            case SPRING -> assertThat(kind.cpuSeconds()).isEqualTo(SPRING_CPU_SECONDS);
            default -> throw new AssertionError("add this runtime's pinned cpuSeconds above: " + kind);
        }
        switch (kind) {
            case VITEST, DOTNET, SPRING -> assertThat(kind.workMb()).isEqualTo(64L);
            case DOTNET_WEB -> assertThat(kind.workMb()).isEqualTo(160L);
            default -> throw new AssertionError("add this runtime's pinned workMb above: " + kind);
        }
    }

    @ParameterizedTest
    @EnumSource(RuntimeKind.class)
    void theRunnerScriptTravelsWithTheAgentAsABashScript(RuntimeKind kind) throws RunException, IOException {
        byte[] script = SupervisedStdin.runner(kind);
        Path imageCopy = REPO.resolve("images").resolve(kind.imageFolder()).resolve("runner.sh");

        assertThat(new String(script, StandardCharsets.UTF_8)).startsWith("#!/usr/bin/env bash\n")
                .doesNotContain("\r");
        if (Files.exists(imageCopy)) {
            assertThat(script).as("the agent copy must be the one of %s", imageCopy)
                    .isEqualTo(Files.readAllBytes(imageCopy));
        }
    }

    @ParameterizedTest
    @EnumSource(RuntimeKind.class)
    void aBudgetVariableIsOneTheRunnerScriptReads(RuntimeKind kind) throws RunException {
        // The supervisor does not export it: SupervisedSpec puts it in the environment of the container.
        if (kind.budgetVariable() != null) {
            assertThat(new String(SupervisedStdin.runner(kind), StandardCharsets.UTF_8)).contains(kind.budgetVariable());
        }
    }

    @ParameterizedTest
    @EnumSource(RuntimeKind.class)
    void theImageRunsBehindTheSupervisor(RuntimeKind kind) throws IOException {
        String dockerfile = Files.readString(REPO.resolve("images").resolve(kind.imageFolder()).resolve("Dockerfile"),
                StandardCharsets.UTF_8);

        // The build context differs by image (images/ for most, the repo root for one built with context=.), so the
        // source side of the COPY is images/common/supervisor.sh there and common/supervisor.sh everywhere else.
        assertThat(dockerfile).containsPattern("COPY (images/)?common/supervisor\\.sh /opt/sandbox/supervisor\\.sh");
        assertThat(dockerfile).contains("@sha256:", "C.UTF-8",
                "chmod 0111 /opt/sandbox/bash-nd", "USER 1000:1000",
                "ENTRYPOINT [\"/opt/sandbox/bash-nd\", \"/opt/sandbox/supervisor.sh\"]");
    }

    @ParameterizedTest
    @EnumSource(RuntimeKind.class)
    void theReportIsOneTheImageWrites(RuntimeKind kind) throws IOException, RunException {
        StringBuilder sources = new StringBuilder(withoutComments(
                new String(SupervisedStdin.runner(kind), StandardCharsets.UTF_8)));
        try (Stream<Path> files = Files.walk(REPO.resolve("images").resolve(kind.imageFolder()))) {
            for (Path file : files.filter(Files::isRegularFile).toList()) {
                sources.append(withoutComments(new String(Files.readAllBytes(file), StandardCharsets.ISO_8859_1)));
            }
        }

        assertThat(sources).as("the runner script or the image of %s uses %s outside a comment", kind,
                kind.reportName()).contains(kind.reportName());
    }

    /** Drops the lines that are only a comment, so a mention in one cannot stand in for the real use. */
    private static String withoutComments(String text) {
        return text.lines().filter(line -> !line.stripLeading().startsWith("#")
                && !line.stripLeading().startsWith("//")).collect(Collectors.joining("\n"));
    }

    @Test
    void everyRuntimeHasItsOwnScript() {
        // DOTNET_WEB shares its image with DOTNET (dotnet10-mstest): same toolchain, a different trusted script.
        // The runner script, not the image, is what must stay unique per runtime.
        assertThat(List.of(RuntimeKind.values())).extracting(RuntimeKind::runnerScript).doesNotHaveDuplicates();
    }
}
