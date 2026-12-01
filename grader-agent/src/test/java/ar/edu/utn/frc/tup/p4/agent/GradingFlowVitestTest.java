package ar.edu.utn.frc.tup.p4.agent;

import static ar.edu.utn.frc.tup.p4.agent.SupervisedFlowFixture.tar;
import static ar.edu.utn.frc.tup.p4.agent.run.SupervisedFixtures.junit;
import static ar.edu.utn.frc.tup.p4.agent.run.SupervisedFixtures.testcase;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ar.edu.utn.frc.tup.p4.agent.SupervisedFlowFixture.FakeSupervised;
import ar.edu.utn.frc.tup.p4.agent.run.ContainerRunner;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

/** The flow of a Vitest job: the bundle goes in on stdin and the result comes out of the envelope. */
@Timeout(30)
class GradingFlowVitestTest {

    private static final String TESTS_ROOT = "owner-repo-0123abc/template/tests/generated/";
    private static final String FILE = "generated.test.js";
    private static final String MANIFEST = """
            {
              "schema_version": 1,
              "job_id": "42",
              "runner": {
                "image": "ghcr.io/org/node22-vitest@sha256:%s",
                "kind": "vitest",
                "limits": {"cpus": 2, "memory_mb": 512, "pids": 128, "timeout_sec": 60, "max_result_bytes": 1048576}
              },
              "material": {"source": "/grading-jobs/42/source.tar", "tests": "/grading-jobs/42/tests.tar",
                           "tests_path": "template/tests/generated"},
              "overlay": "TESTS_OVERRIDE_SOURCE",
              "suites": [
                {"id": "basics", "classes": ["generated.test.js"], "timeout_seconds": 30}
              ],
              "result": "/grading-jobs/42/result"
            }
            """.formatted("c".repeat(64));

    @TempDir
    Path workDir;

    private SupervisedFlowFixture api;

    @BeforeEach
    void startServer() throws IOException {
        api = new SupervisedFlowFixture(MANIFEST, tar("owner-repo-0123abc/src/sum.js", "exports.sum = (a, b) => a + b"),
                tar(TESTS_ROOT + FILE, "hidden tests", TESTS_ROOT + "grading.yml", "secret: true"));
    }

    @AfterEach
    void stopServer() {
        api.close();
    }

    private GradingFlow flow(ContainerRunner runner) {
        return api.flow(runner, workDir);
    }

    @Test
    void runsTheImageBehindTheSupervisorWithTheBundleAndPostsTheResultOfTheReport() throws Exception {
        FakeSupervised runner = new FakeSupervised("FINISHED", 1,
                junit(testcase(FILE, "math > adds", ""), testcase(FILE, "math > breaks", "<failure/>")));

        flow(runner).run();

        assertThat(runner.job.image()).isEqualTo("ghcr.io/org/node22-vitest@sha256:" + "c".repeat(64));
        assertThat(runner.job.limits().memoryMb()).isEqualTo(512);
        assertThat(runner.job.hint()).isEqualTo("42");
        assertThat(runner.nonce).matches("[0-9a-f]{32}");
        assertThat(runner.script).startsWith("#!/usr/bin/env bash").contains("vitest");
        // The tests of the repository overlay the project, and the grading config never travels.
        assertThat(runner.bundle).containsOnlyKeys("src/sum.js", FILE).containsEntry(FILE, "hidden tests");
        assertThat(api.posted).singleElement().satisfies(body -> {
            assertThat(body.get("status").asString()).isEqualTo("COMPLETED");
            assertThat(body.get("compilation").get("status").asString()).isEqualTo("OK");
            assertThat(body.get("tests")).hasSize(2);
            assertThat(body.get("tests").get(1).get("status").asString()).isEqualTo("FAILED");
            assertThat(body.get("evidence").get("stdout").asString()).isEqualTo("out");
        });
    }

    @Test
    void doesNotCreateARunFolder() throws Exception {
        flow(new FakeSupervised("FINISHED", 0, junit(testcase(FILE, "a", "")))).run();

        try (Stream<Path> files = Files.list(workDir)) {
            assertThat(files.count()).isZero();
        }
    }

    @Test
    void aFailureOfOursBecomesAnInfraErrorResult() throws Exception {
        flow(new FakeSupervised("KILLED", null, null)).run();

        assertThat(api.posted).singleElement().satisfies(body -> {
            assertThat(body.get("status").asString()).isEqualTo("INFRA_ERROR");
            assertThat(body.get("cause").get("code").asString()).isEqualTo("runner_failed");
        });
    }

    @Test
    void aTestsTarballWithoutJavaScriptIsRejectedAsTheTestsArchive() {
        api.testsTar = tar(TESTS_ROOT + "grading.yml", "x", TESTS_ROOT + "A.java", "class A {}");

        assertThatThrownBy(() -> flow(new FakeSupervised("FINISHED", 0, null)).run())
                .isInstanceOf(GradingFlowException.class);
        assertThat(api.posted).singleElement().satisfies(body -> {
            assertThat(body.get("status").asString()).isEqualTo("INFRA_ERROR");
            assertThat(body.get("cause").get("code").asString()).isEqualTo("tests_archive_rejected");
        });
    }

    @Test
    void aSourceTarballWithAnUnsafePathIsRejectedAsTheSourceArchive() {
        api.sourceTar = tar("owner-repo-0123abc/../escape.js", "x");

        assertThatThrownBy(() -> flow(new FakeSupervised("FINISHED", 0, null)).run())
                .isInstanceOf(GradingFlowException.class);
        assertThat(api.posted).singleElement().satisfies(body ->
                assertThat(body.get("cause").get("code").asString()).isEqualTo("source_archive_rejected"));
    }

    @Test
    void aRunnerThatCannotRunSupervisedImagesLeavesAnInfraErrorResult() {
        ContainerRunner javaOnly = (job, stdin) -> null;

        assertThatThrownBy(() -> flow(javaOnly).run()).isInstanceOf(GradingFlowException.class);
        assertThat(new ArrayList<>(api.posted)).singleElement().satisfies(body ->
                assertThat(body.get("cause").get("code").asString()).isEqualTo("runner_unavailable"));
    }
}
