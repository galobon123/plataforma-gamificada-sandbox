package ar.edu.utn.frc.tup.p4.agent;

import static ar.edu.utn.frc.tup.p4.agent.SupervisedFlowFixture.tar;
import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.p4.agent.SupervisedFlowFixture.FakeSupervised;
import ar.edu.utn.frc.tup.p4.agent.run.SupervisedJob;
import java.io.IOException;
import java.nio.file.Path;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

/** The flow of a C# job: the private MSTest project and the student project go in on stdin, the result comes out. */
@Timeout(30)
class GradingFlowDotnetTest {

    private static final String ROOT = "owner-repo-0123abc/";
    private static final String MANIFEST = """
            {
              "schema_version": 1,
              "job_id": "42",
              "runner": {
                "image": "ghcr.io/org/dotnet10-mstest@sha256:%s",
                "kind": "dotnet",
                "limits": {"cpus": 1, "memory_mb": 512, "pids": 128, "timeout_sec": 60, "max_result_bytes": 1048576}
              },
              "material": {"source": "/grading-jobs/42/source.tar", "tests": "/grading-jobs/42/tests.tar",
                           "tests_path": "tests"},
              "overlay": "TESTS_OVERRIDE_SOURCE",
              "suites": [
                {"id": "addition", "classes": ["Exercise.Hidden.AdditionTests"], "timeout_seconds": 60}
              ],
              "result": "/grading-jobs/42/result"
            }
            """.formatted("d".repeat(64));

    @TempDir
    Path workDir;

    private SupervisedFlowFixture api;

    @BeforeEach
    void startServer() throws IOException {
        api = new SupervisedFlowFixture(MANIFEST,
                tar(ROOT + "src/Exercise/Exercise.csproj", "project", ROOT + "src/Exercise/packages.lock.json", "lock",
                        ROOT + "src/Exercise/Solution.cs", "source"),
                tar(ROOT + "tests/hidden/HiddenTests.csproj", "hidden project",
                        ROOT + "tests/hidden/packages.lock.json", "hidden lock",
                        ROOT + "tests/hidden/AdditionTests.cs", "hidden tests",
                        ROOT + "tests/reference/Solution.cs", "secret reference",
                        ROOT + "tests/grading.yml", "secret: true"));
    }

    @AfterEach
    void stopServer() {
        api.close();
    }

    @Test
    void runsTheDotnetImageWithItsScriptAndBundleAndReadsItsEnvelope() throws Exception {
        // 81 is what runner.sh leaves when the student's code does not compile: only the .NET results know it.
        FakeSupervised runner = new FakeSupervised("FINISHED", 81, null);

        api.flow(runner, workDir).run();

        assertThat(runner.job.kind()).isEqualTo(SupervisedJob.RuntimeKind.DOTNET);
        assertThat(runner.job.image()).isEqualTo("ghcr.io/org/dotnet10-mstest@sha256:" + "d".repeat(64));
        assertThat(runner.job.hint()).isEqualTo("42");
        assertThat(runner.script).startsWith("#!/usr/bin/env bash").contains("dotnet test");
        // Only the student's sources travel with the private project: the student's own project and lockfile, the
        // reference and the grading config never do.
        assertThat(runner.bundle).containsOnlyKeys("src/Exercise/Solution.cs", "tests/hidden/HiddenTests.csproj",
                "tests/hidden/packages.lock.json", "tests/hidden/AdditionTests.cs");
        assertThat(api.posted).singleElement().satisfies(body -> {
            assertThat(body.get("status").asString()).isEqualTo("COMPLETED");
            assertThat(body.get("compilation").get("status").asString()).isEqualTo("FAILED");
            assertThat(body.get("tests")).isEmpty();
        });
    }
}
