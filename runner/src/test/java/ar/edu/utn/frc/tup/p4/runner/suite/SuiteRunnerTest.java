package ar.edu.utn.frc.tup.p4.runner.suite;

import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.Duration;
import java.util.List;
import java.util.OptionalLong;
import java.util.concurrent.atomic.AtomicLong;

import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import ar.edu.utn.frc.tup.p4.runner.process.ProcessGroup;
import ar.edu.utn.frc.tup.p4.runner.result.Invocation;
import ar.edu.utn.frc.tup.p4.runner.result.InvocationStatus;
import ar.edu.utn.frc.tup.p4.runner.result.SuiteStatus;
import ar.edu.utn.frc.tup.p4.runner.suites.SuiteSpec;

import static org.assertj.core.api.Assertions.assertThat;

@SuppressWarnings("PMD.CommentSize")
class SuiteRunnerTest {

    /** Generous limit for suites that must end normally: starting a JVM with the launcher is slow on a loaded host. */
    private static final Duration NORMAL_TIMEOUT = Duration.ofSeconds(30);

    @TempDir
    Path workDir;

    /**
     * The classpath of the child JVM: the one of this test plus the launcher. The pom keeps the launcher out of the
     * test classpath (its pinned version does not match the Jupiter of the tests), but the child needs one, so the
     * jar that matches the platform engine of this run is taken from the same Maven repository.
     */
    private String getClasspath() {
        String classpath = System.getProperty("java.class.path");
        try {
            Path engineJar = Path.of(org.junit.platform.engine.TestEngine.class.getProtectionDomain()
                    .getCodeSource().getLocation().toURI());
            Path version = engineJar.getParent();
            Path launcher = version.getParent().getParent().resolve("junit-platform-launcher")
                    .resolve(version.getFileName()).resolve("junit-platform-launcher-" + version.getFileName() + ".jar");
            if (Files.isRegularFile(launcher) && !classpath.contains(launcher.toString())) {
                return classpath + java.io.File.pathSeparator + launcher;
            }
        } catch (java.net.URISyntaxException | RuntimeException e) {
            // Keep the plain classpath: the tests then report the missing launcher themselves.
        }
        return classpath;
    }

    @Test
    void fastSamplePasses() {
        Assumptions.assumeTrue(ProcessGroup.isSupported());
        SuiteSpec spec = new SuiteSpec("fast", List.of("ar.edu.utn.frc.tup.p4.runner.suite.samples.FastSample"), List.of(), NORMAL_TIMEOUT);
        SuiteRun run = SuiteRunner.run(spec, workDir, getClasspath());

        assertThat(run.result().status()).isEqualTo(SuiteStatus.COMPLETED);
        assertThat(run.result().discovered()).hasSize(1);
        assertThat(run.invocations()).hasSize(1);
        assertThat(run.invocations().get(0).status()).isEqualTo(InvocationStatus.PASSED);
        assertThat(run.invocations().get(0).tags()).containsExactly("fast");
    }

    @Test
    void redSampleFails() {
        Assumptions.assumeTrue(ProcessGroup.isSupported());
        SuiteSpec spec = new SuiteSpec("red", List.of("ar.edu.utn.frc.tup.p4.runner.suite.samples.RedSample"), List.of(), NORMAL_TIMEOUT);
        SuiteRun run = SuiteRunner.run(spec, workDir, getClasspath());

        assertThat(run.result().status()).isEqualTo(SuiteStatus.COMPLETED);
        assertThat(run.invocations()).hasSize(1);
        assertThat(run.invocations().get(0).status()).isEqualTo(InvocationStatus.FAILED);
    }

    @Test
    void errorSampleFailsWithException() {
        Assumptions.assumeTrue(ProcessGroup.isSupported());
        SuiteSpec spec = new SuiteSpec("error", List.of("ar.edu.utn.frc.tup.p4.runner.suite.samples.ErrorSample"), List.of(), NORMAL_TIMEOUT);
        SuiteRun run = SuiteRunner.run(spec, workDir, getClasspath());

        assertThat(run.result().status()).isEqualTo(SuiteStatus.COMPLETED);
        assertThat(run.invocations()).hasSize(1);
        assertThat(run.invocations().get(0).status()).isEqualTo(InvocationStatus.ERROR);
    }

    @Test
    void disabledSampleIsSkipped() {
        Assumptions.assumeTrue(ProcessGroup.isSupported());
        SuiteSpec spec = new SuiteSpec("disabled", List.of("ar.edu.utn.frc.tup.p4.runner.suite.samples.DisabledSample"), List.of(), NORMAL_TIMEOUT);
        SuiteRun run = SuiteRunner.run(spec, workDir, getClasspath());

        assertThat(run.result().status()).isEqualTo(SuiteStatus.COMPLETED);
        assertThat(run.invocations()).hasSize(1);
        assertThat(run.invocations().get(0).status()).isEqualTo(InvocationStatus.SKIPPED);
    }

    @Test
    void parameterizedYieldsMultipleInvocations() {
        Assumptions.assumeTrue(ProcessGroup.isSupported());
        SuiteSpec spec = new SuiteSpec("param", List.of("ar.edu.utn.frc.tup.p4.runner.suite.samples.ParameterizedSample"), List.of(), NORMAL_TIMEOUT);
        SuiteRun run = SuiteRunner.run(spec, workDir, getClasspath());

        assertThat(run.result().status()).isEqualTo(SuiteStatus.COMPLETED);
        assertThat(run.result().discovered()).hasSize(1);
        assertThat(run.invocations()).hasSize(3); // 3 parameter values
    }

    @Test
    void exitMidwayYieldsError() {
        Assumptions.assumeTrue(ProcessGroup.isSupported());
        SuiteSpec spec = new SuiteSpec("exit", List.of("ar.edu.utn.frc.tup.p4.runner.suite.samples.ExitSample"), List.of(), NORMAL_TIMEOUT);
        SuiteRun run = SuiteRunner.run(spec, workDir, getClasspath());

        assertThat(run.result().status()).isEqualTo(SuiteStatus.ERROR);
    }

    @Test
    void infiniteLoopYieldsTimeout() {
        Assumptions.assumeTrue(ProcessGroup.isSupported());
        SuiteSpec spec = new SuiteSpec("timeout", List.of("ar.edu.utn.frc.tup.p4.runner.suite.samples.InfiniteLoopSample"), List.of(), Duration.ofSeconds(2));
        SuiteRun run = SuiteRunner.run(spec, workDir, getClasspath());

        assertThat(run.result().status()).isEqualTo(SuiteStatus.TIMEOUT);
    }

    @Test
    void oomYieldsOomStatus() {
        Assumptions.assumeTrue(ProcessGroup.isSupported());
        SuiteSpec spec = new SuiteSpec("oom", List.of("ar.edu.utn.frc.tup.p4.runner.suite.samples.OutOfMemorySample"), List.of(), NORMAL_TIMEOUT);
        SuiteRun run = SuiteRunner.run(spec, workDir, getClasspath());

        assertThat(run.result().status()).isEqualTo(SuiteStatus.OOM);
    }

    @Test
    void anExitCodeOf3WithoutTheOomMarkerIsAnErrorAndNotOutOfMemory() {
        Assumptions.assumeTrue(ProcessGroup.isSupported());
        SuiteSpec spec = new SuiteSpec("exit-three",
                List.of("ar.edu.utn.frc.tup.p4.runner.suite.samples.ExitThreeSample"), List.of(), NORMAL_TIMEOUT);

        SuiteRun run = SuiteRunner.run(spec, workDir, getClasspath());

        assertThat(run.result().status()).isEqualTo(SuiteStatus.ERROR);
    }

    @Test
    void anExitCodeOf3IsNotCorroboratedByAnOomKillOfTheCgroup() {
        Assumptions.assumeTrue(ProcessGroup.isSupported());
        SuiteSpec spec = new SuiteSpec("exit-three-cgroup",
                List.of("ar.edu.utn.frc.tup.p4.runner.suite.samples.ExitThreeSample"), List.of(), NORMAL_TIMEOUT);
        AtomicLong oomKills = new AtomicLong(4);

        SuiteRun run = SuiteRunner.run(spec, workDir, getClasspath(), ProcessGroup::killAll,
                () -> OptionalLong.of(oomKills.getAndIncrement()));

        // The cgroup counter only corroborates a SIGKILL: a heap OutOfMemoryError never moves it.
        assertThat(run.result().status()).isEqualTo(SuiteStatus.ERROR);
    }

    @Test
    void anOutOfMemoryErrorThrownByTheStudentCodeIsAnErrorAndNotOutOfMemory() {
        Assumptions.assumeTrue(ProcessGroup.isSupported());
        SuiteSpec spec = new SuiteSpec("thrown-oom",
                List.of("ar.edu.utn.frc.tup.p4.runner.suite.samples.ThrownOomSample"), List.of(), NORMAL_TIMEOUT);

        SuiteRun run = SuiteRunner.run(spec, workDir, getClasspath());

        // It reaches the catch of SuiteChild (exit 3), but only the JVM hook of a real out of memory leaves the marker.
        assertThat(run.result().status()).isEqualTo(SuiteStatus.ERROR);
    }

    @Test
    void theHeapOptionFollowsTheRequestedBudget() {
        assertThat(SuiteRunner.heapOption(96)).isEqualTo("-Xmx96m");
        assertThat(SuiteRunner.heapOption(352)).isEqualTo("-Xmx352m");
        assertThat(SuiteRunner.heapOption(864)).isEqualTo("-Xmx864m");
    }

    @Test
    void aSuiteThatNeedsMoreThanTheDefaultHeapPassesWhenTheBudgetIsBigger() {
        Assumptions.assumeTrue(ProcessGroup.isSupported());
        SuiteSpec spec = new SuiteSpec("hungry",
                List.of("ar.edu.utn.frc.tup.p4.runner.suite.samples.HeapHungrySample"), List.of(), NORMAL_TIMEOUT);

        assertThat(SuiteRunner.run(spec, workDir, getClasspath()).result().status()).isEqualTo(SuiteStatus.OOM);
        assertThat(SuiteRunner.run(spec, workDir, getClasspath(), 864).result().status())
                .isEqualTo(SuiteStatus.COMPLETED);
    }

    @Test
    void aSigkillThatTheCgroupDidNotCountAsAnOomKillIsAnError() {
        Assumptions.assumeTrue(ProcessGroup.isSupported());
        SuiteSpec spec = new SuiteSpec("self-kill",
                List.of("ar.edu.utn.frc.tup.p4.runner.suite.samples.SelfSigkillSample"), List.of(), NORMAL_TIMEOUT);

        SuiteRun run = SuiteRunner.run(spec, workDir, getClasspath(), ProcessGroup::killAll, () -> OptionalLong.of(0));

        assertThat(run.result().status()).isEqualTo(SuiteStatus.ERROR);
    }

    @Test
    void aSigkillWithoutAReadableCgroupIsAnError() {
        Assumptions.assumeTrue(ProcessGroup.isSupported());
        SuiteSpec spec = new SuiteSpec("self-kill-unknown",
                List.of("ar.edu.utn.frc.tup.p4.runner.suite.samples.SelfSigkillSample"), List.of(), NORMAL_TIMEOUT);

        SuiteRun run = SuiteRunner.run(spec, workDir, getClasspath(), ProcessGroup::killAll, OptionalLong::empty);

        assertThat(run.result().status()).isEqualTo(SuiteStatus.ERROR);
    }

    @Test
    void aSigkillWhileTheCgroupCountsANewOomKillIsOutOfMemory() {
        Assumptions.assumeTrue(ProcessGroup.isSupported());
        SuiteSpec spec = new SuiteSpec("cgroup-oom",
                List.of("ar.edu.utn.frc.tup.p4.runner.suite.samples.SelfSigkillSample"), List.of(), NORMAL_TIMEOUT);
        AtomicLong oomKills = new AtomicLong(4);

        SuiteRun run = SuiteRunner.run(spec, workDir, getClasspath(), ProcessGroup::killAll,
                () -> OptionalLong.of(oomKills.getAndIncrement()));

        assertThat(run.result().status()).isEqualTo(SuiteStatus.OOM);
    }

    @Test
    void childProcessDoesNotHangSuite() {
        Assumptions.assumeTrue(ProcessGroup.isSupported());
        SuiteSpec spec = new SuiteSpec("child", List.of("ar.edu.utn.frc.tup.p4.runner.suite.samples.ChildProcessSample"), List.of(), NORMAL_TIMEOUT);
        long start = System.currentTimeMillis();
        SuiteRun run = SuiteRunner.run(spec, workDir, getClasspath());
        long end = System.currentTimeMillis();

        assertThat(run.result().status()).isEqualTo(SuiteStatus.COMPLETED);
        // It shouldn't wait for 60 seconds.
        assertThat(end - start).isLessThan(10000);
    }

    @Test
    void missingClassYieldsError() {
        Assumptions.assumeTrue(ProcessGroup.isSupported());
        SuiteSpec spec = new SuiteSpec("missing", List.of("org.missing.Class"), List.of(), NORMAL_TIMEOUT);
        SuiteRun run = SuiteRunner.run(spec, workDir, getClasspath());

        assertThat(run.result().status()).isEqualTo(SuiteStatus.ERROR);
    }

    @Test
    void aParameterizedMethodWithAFailingInvocationIsOneDiscoveredTestWithBothInvocations() {
        Assumptions.assumeTrue(ProcessGroup.isSupported());
        SuiteSpec spec = new SuiteSpec("failing-param",
                List.of("ar.edu.utn.frc.tup.p4.runner.suite.samples.FailingParameterizedSample"), List.of(),
                NORMAL_TIMEOUT);

        SuiteRun run = SuiteRunner.run(spec, workDir, getClasspath());

        assertThat(run.result().status()).isEqualTo(SuiteStatus.COMPLETED);
        assertThat(run.result().discovered()).hasSize(1);
        assertThat(run.invocations()).extracting(Invocation::status)
                .containsExactlyInAnyOrder(InvocationStatus.PASSED, InvocationStatus.FAILED);
    }

    @Test
    void aParameterizedMethodDisabledAsAWholeIsDiscoveredAndSkipped() {
        Assumptions.assumeTrue(ProcessGroup.isSupported());
        SuiteSpec spec = new SuiteSpec("disabled-param",
                List.of("ar.edu.utn.frc.tup.p4.runner.suite.samples.DisabledParameterizedSample"), List.of(),
                NORMAL_TIMEOUT);

        SuiteRun run = SuiteRunner.run(spec, workDir, getClasspath());

        assertThat(run.result().status()).isEqualTo(SuiteStatus.COMPLETED);
        assertThat(run.result().discovered()).hasSize(1);
        assertThat(run.invocations()).extracting(Invocation::status).containsExactly(InvocationStatus.SKIPPED);
    }

    @Test
    void forgedResultLinesForUndiscoveredTestsAreIgnoredEvenIfRunFails() {
        Assumptions.assumeTrue(ProcessGroup.isSupported());
        SuiteSpec spec = new SuiteSpec("forged",
                List.of("ar.edu.utn.frc.tup.p4.runner.suite.samples.ForgedLineSample"), List.of(),
                NORMAL_TIMEOUT);

        SuiteRun run = SuiteRunner.run(spec, workDir, getClasspath());

        assertThat(run.result().status()).isEqualTo(SuiteStatus.ERROR);
        // It must not contain the forged invocation, because it was not discovered
        assertThat(run.invocations()).isEmpty();
        // Just to be sure it does not throw
        org.junit.jupiter.api.Assertions.assertDoesNotThrow(() ->
            new ar.edu.utn.frc.tup.p4.runner.result.RunnerResults(
                ar.edu.utn.frc.tup.p4.runner.result.CompilationStatus.OK,
                List.of(run.result()), run.invocations()
            )
        );
    }

    @Test
    void theKeyIsOffStdinBeforeTheStudentsStaticInit() {
        Assumptions.assumeTrue(ProcessGroup.isSupported());
        SuiteSpec spec = new SuiteSpec("static-init",
                List.of("ar.edu.utn.frc.tup.p4.runner.suite.samples.StaticInitCheckSample"), List.of(),
                NORMAL_TIMEOUT);

        SuiteRun run = SuiteRunner.run(spec, workDir, getClasspath());

        assertThat(run.result().status()).isEqualTo(SuiteStatus.COMPLETED);
    }

    @Test
    void theChildRefusesToRunWithoutAKeyOnStdin() throws Exception {
        Assumptions.assumeTrue(ProcessGroup.isSupported());
        String javaCommand = ProcessHandle.current().info().command()
                .orElseGet(() -> System.getProperty("java.home") + "/bin/java");

        Process process = new ProcessBuilder(javaCommand, "-cp", getClasspath(),
                "ar.edu.utn.frc.tup.p4.runner.suite.SuiteChild",
                "ar.edu.utn.frc.tup.p4.runner.suite.samples.FastSample")
                .redirectError(ProcessBuilder.Redirect.DISCARD).start();
        process.getOutputStream().close();
        byte[] stdout = process.getInputStream().readAllBytes();
        boolean finished = process.waitFor(10, java.util.concurrent.TimeUnit.SECONDS);

        assertThat(finished).isTrue();
        assertThat(process.exitValue()).isEqualTo(2); // EXIT_ERROR
        assertThat(stdout).as("nothing is signed without a key").isEmpty();
    }

    @Test
    void classLevelFailureYieldsError() {
        Assumptions.assumeTrue(ProcessGroup.isSupported());
        SuiteSpec spec1 = new SuiteSpec("before-all-fails",
                List.of("ar.edu.utn.frc.tup.p4.runner.suite.samples.BeforeAllFailsSample"), List.of(),
                NORMAL_TIMEOUT);
        SuiteRun run1 = SuiteRunner.run(spec1, workDir, getClasspath());
        assertThat(run1.result().status()).isEqualTo(SuiteStatus.ERROR);

        SuiteSpec spec2 = new SuiteSpec("static-init-fails",
                List.of("ar.edu.utn.frc.tup.p4.runner.suite.samples.StaticInitFailsSample"), List.of(),
                NORMAL_TIMEOUT);
        SuiteRun run2 = SuiteRunner.run(spec2, workDir, getClasspath());
        assertThat(run2.result().status()).isEqualTo(SuiteStatus.ERROR);
    }

    @Test
    void childStdinIsClosed() {
        Assumptions.assumeTrue(ProcessGroup.isSupported());
        SuiteSpec spec = new SuiteSpec("stdin-test",
                List.of("ar.edu.utn.frc.tup.p4.runner.suite.samples.StdinReaderSample"), List.of(),
                NORMAL_TIMEOUT);
        SuiteRun run = SuiteRunner.run(spec, workDir, getClasspath());
        assertThat(run.result().status()).isEqualTo(SuiteStatus.COMPLETED);
    }

    @Test
    void aSuiteWithSeveralMethodsRunsEveryOneOfThem() {
        Assumptions.assumeTrue(ProcessGroup.isSupported());
        SuiteSpec spec = new SuiteSpec("many",
                List.of("ar.edu.utn.frc.tup.p4.runner.suite.samples.MultiMethodSample"), List.of("first", "third"),
                NORMAL_TIMEOUT);

        SuiteRun run = SuiteRunner.run(spec, workDir, getClasspath());

        assertThat(run.result().status()).isEqualTo(SuiteStatus.COMPLETED);
        assertThat(run.result().discovered()).extracting(t -> t.methodName()).containsExactlyInAnyOrder("first", "third");
        assertThat(run.invocations()).extracting(i -> i.test().methodName()).containsExactlyInAnyOrder("first", "third");
    }

    @Test
    void aClassDisabledAsAWholeIsDiscoveredAndEveryMethodIsSkipped() {
        Assumptions.assumeTrue(ProcessGroup.isSupported());
        SuiteSpec spec = new SuiteSpec("disabled-class",
                List.of("ar.edu.utn.frc.tup.p4.runner.suite.samples.DisabledClassSample"), List.of(), NORMAL_TIMEOUT);

        SuiteRun run = SuiteRunner.run(spec, workDir, getClasspath());

        assertThat(run.result().status()).isEqualTo(SuiteStatus.COMPLETED);
        assertThat(run.result().discovered()).hasSize(2);
        assertThat(run.invocations()).extracting(Invocation::status)
                .containsExactly(InvocationStatus.SKIPPED, InvocationStatus.SKIPPED);
    }

    @Test
    void anOutOfMemoryErrorInAnotherThreadIsReportedAsOutOfMemory() {
        Assumptions.assumeTrue(ProcessGroup.isSupported());
        SuiteSpec spec = new SuiteSpec("oom-thread",
                List.of("ar.edu.utn.frc.tup.p4.runner.suite.samples.OffMainThreadOomSample"), List.of(), NORMAL_TIMEOUT);

        SuiteRun run = SuiteRunner.run(spec, workDir, getClasspath());

        assertThat(run.result().status()).isEqualTo(SuiteStatus.OOM);
    }

    @Test
    void theProtocolFileIsNotInTheDirectoryTheStudentCodeRunsIn() {
        Assumptions.assumeTrue(ProcessGroup.isSupported());
        SuiteSpec spec = new SuiteSpec("cwd-probe",
                List.of("ar.edu.utn.frc.tup.p4.runner.suite.samples.CwdProbeSample"), List.of(), NORMAL_TIMEOUT);

        SuiteRun run = SuiteRunner.run(spec, workDir, getClasspath());

        assertThat(run.invocations()).extracting(Invocation::status).containsExactly(InvocationStatus.PASSED);
        assertThat(run.result().status()).isEqualTo(SuiteStatus.COMPLETED);
    }

    @Test
    void theProtocolFileIsRemovedWhenTheSuiteEnds() throws Exception {
        Assumptions.assumeTrue(ProcessGroup.isSupported());
        Path tmp = Path.of(System.getProperty("java.io.tmpdir"));
        SuiteSpec spec = new SuiteSpec("cleanup",
                List.of("ar.edu.utn.frc.tup.p4.runner.suite.samples.FastSample"), List.of(), NORMAL_TIMEOUT);

        SuiteRunner.run(spec, workDir, getClasspath());

        try (java.util.stream.Stream<Path> left = java.nio.file.Files.list(workDir)) {
            assertThat(left.filter(p -> p.getFileName().toString().contains("suite-protocol-")).toList())
                    .as("a directory of the protocol is left behind in workDir").isEmpty();
        }
        try (java.util.stream.Stream<Path> left = java.nio.file.Files.list(tmp)) {
            assertThat(left.filter(p -> p.getFileName().toString().contains("suite-protocol-")).toList())
                    .as("a directory of the protocol is left behind in tmp").isEmpty();
        }
    }

    /**
     * The student shares the JVM with the writer of the protocol and, before the channel was isolated, could read its
     * path from the arguments of its own JVM and append valid lines. The path is gone (the channel is an anonymous pipe)
     * and every line carries an HMAC whose key the student never receives, so the forgery is an error, never a PASSED.
     */
    @Test
    void aStudentThatSearchesTheProtocolFileCannotForgeAPassedResult() {
        Assumptions.assumeTrue(ProcessGroup.isSupported());
        SuiteSpec spec = new SuiteSpec("forge",
                List.of("ar.edu.utn.frc.tup.p4.runner.suite.samples.ValidForgeSample"), List.of(), NORMAL_TIMEOUT);

        SuiteRun run = SuiteRunner.run(spec, workDir, getClasspath());

        assertThat(run.result().status()).isEqualTo(SuiteStatus.ERROR);
        assertThat(run.invocations()).extracting(Invocation::status).doesNotContain(InvocationStatus.PASSED);
    }

    @Test
    void aStudentThatScansItsOpenDescriptorsCannotForgeAPassedResult() {
        Assumptions.assumeTrue(ProcessGroup.isSupported());
        SuiteSpec spec = new SuiteSpec("fd-forge",
                List.of("ar.edu.utn.frc.tup.p4.runner.suite.samples.FdScanForgeSample"), List.of(), NORMAL_TIMEOUT);

        SuiteRun run = SuiteRunner.run(spec, workDir, getClasspath());

        assertThat(run.result().status()).isEqualTo(SuiteStatus.ERROR);
        assertThat(run.invocations()).extracting(Invocation::status).doesNotContain(InvocationStatus.PASSED);
    }

    @Test
    void unsignedLinesWrittenToStandardOutputCannotForgeAPassedResult() {
        Assumptions.assumeTrue(ProcessGroup.isSupported());
        SuiteSpec spec = new SuiteSpec("stdout-forge",
                List.of("ar.edu.utn.frc.tup.p4.runner.suite.samples.StdoutForgeSample"), List.of(), NORMAL_TIMEOUT);

        SuiteRun run = SuiteRunner.run(spec, workDir, getClasspath());

        assertThat(run.result().status()).isEqualTo(SuiteStatus.ERROR);
        assertThat(run.invocations()).extracting(Invocation::status).doesNotContain(InvocationStatus.PASSED);
    }

    @Test
    void anHonestSuiteThatPrintsALotToItsOutputStillCompletes() {
        Assumptions.assumeTrue(ProcessGroup.isSupported());
        SuiteSpec spec = new SuiteSpec("noisy",
                List.of("ar.edu.utn.frc.tup.p4.runner.suite.samples.NoisyStdoutSample"), List.of(), NORMAL_TIMEOUT);

        SuiteRun run = SuiteRunner.run(spec, workDir, getClasspath());

        assertThat(run.result().status()).isEqualTo(SuiteStatus.COMPLETED);
        assertThat(run.invocations()).extracting(Invocation::status).containsExactly(InvocationStatus.PASSED);
    }

    @Test
    void aResultForATestThatWasNotDiscoveredMakesTheProtocolInconsistentAndTheSuiteAnError() {
        Assumptions.assumeTrue(ProcessGroup.isSupported());
        SuiteSpec spec = new SuiteSpec("undiscovered",
                List.of("ar.edu.utn.frc.tup.p4.runner.suite.samples.UndiscoveredResultForgeSample"), List.of(),
                NORMAL_TIMEOUT);

        SuiteRun run = SuiteRunner.run(spec, workDir, getClasspath());

        // The JVM ends normally and every discovered test has its result: only the extra line gives it away.
        assertThat(run.result().status()).isEqualTo(SuiteStatus.ERROR);
        assertThat(run.invocations()).extracting(i -> i.test().className()).doesNotContain("com.hacker.Test");
    }

    @Test
    void aSuiteWhoseProcessesAreNotConfirmedGoneIsAnError() {
        Assumptions.assumeTrue(ProcessGroup.isSupported());
        SuiteSpec spec = new SuiteSpec("not-gone",
                List.of("ar.edu.utn.frc.tup.p4.runner.suite.samples.FastSample"), List.of(), NORMAL_TIMEOUT);

        SuiteRun run = SuiteRunner.run(spec, workDir, getClasspath(), process -> {
            ProcessGroup.killAll(process);
            return false;
        });

        assertThat(run.result().status()).isEqualTo(SuiteStatus.ERROR);
        assertThat(run.invocations()).isEmpty();
    }

    @Test
    void anInterruptionIsAnErrorAndNotATimeoutOfTheStudent() {
        Assumptions.assumeTrue(ProcessGroup.isSupported());
        SuiteSpec spec = new SuiteSpec("interrupted",
                List.of("ar.edu.utn.frc.tup.p4.runner.suite.samples.InfiniteLoopSample"), List.of(), NORMAL_TIMEOUT);

        Thread.currentThread().interrupt();
        SuiteRun run;
        try {
            run = SuiteRunner.run(spec, workDir, getClasspath());
            assertThat(Thread.currentThread().isInterrupted()).as("the interruption is not swallowed").isTrue();
        } finally {
            Thread.interrupted();
        }

        assertThat(run.result().status()).isEqualTo(SuiteStatus.ERROR);
    }

    @Test
    void aCutStreamIsOnlyInformativeWhenTheSuiteWasKilledForTimeOrMemory() {
        assertThat(SuiteRunner.rejectionLevel(SuiteEvents.Rejection.TRUNCATED, true)).isEqualTo(System.Logger.Level.INFO);
        assertThat(SuiteRunner.rejectionLevel(SuiteEvents.Rejection.TRUNCATED, false))
                .isEqualTo(System.Logger.Level.WARNING);
        for (SuiteEvents.Rejection rejection : SuiteEvents.Rejection.values()) {
            if (rejection != SuiteEvents.Rejection.NONE && rejection != SuiteEvents.Rejection.TRUNCATED) {
                assertThat(SuiteRunner.rejectionLevel(rejection, true)).as(rejection.name())
                        .isEqualTo(System.Logger.Level.WARNING);
            }
        }
    }

    @Test
    void invalidResultStatusLineYieldsErrorStatus() {
        Assumptions.assumeTrue(ProcessGroup.isSupported());
        SuiteSpec spec = new SuiteSpec("null-status-forge",
                List.of("ar.edu.utn.frc.tup.p4.runner.suite.samples.NullStatusForgeSample"), List.of(), NORMAL_TIMEOUT);

        SuiteRun run = SuiteRunner.run(spec, workDir, getClasspath());

        assertThat(run.result().status()).isEqualTo(SuiteStatus.ERROR);
    }

    @Test
    void hangingParameterizedTestYieldsTimeoutAndNoInvocationsRecorded() {
        Assumptions.assumeTrue(ProcessGroup.isSupported());
        SuiteSpec spec = new SuiteSpec("hanging-param",
                List.of("ar.edu.utn.frc.tup.p4.runner.suite.samples.HangingParameterizedSample"), List.of(),
                Duration.ofSeconds(10));

        SuiteRun run = SuiteRunner.run(spec, workDir, getClasspath());

        assertThat(run.result().status()).isEqualTo(SuiteStatus.TIMEOUT);
        assertThat(run.result().discovered()).hasSize(1);
        assertThat(run.invocations()).isEmpty();
    }

    @Test
    void suiteWithZeroDiscoveredTestsYieldsErrorStatus() {
        Assumptions.assumeTrue(ProcessGroup.isSupported());
        SuiteSpec spec = new SuiteSpec("no-tests",
                List.of("ar.edu.utn.frc.tup.p4.runner.suite.samples.NoTestsSample"), List.of(), NORMAL_TIMEOUT);

        SuiteRun run = SuiteRunner.run(spec, workDir, getClasspath());

        assertThat(run.result().status()).isEqualTo(SuiteStatus.ERROR);
    }

    @Test
    void requestedMethodDoesNotExistYieldsErrorStatus() {
        Assumptions.assumeTrue(ProcessGroup.isSupported());
        SuiteSpec spec = new SuiteSpec("missing-method",
                List.of("ar.edu.utn.frc.tup.p4.runner.suite.samples.FastSample"), List.of("nonExistent"), NORMAL_TIMEOUT);

        SuiteRun run = SuiteRunner.run(spec, workDir, getClasspath());

        assertThat(run.result().status()).isEqualTo(SuiteStatus.ERROR);
    }

    @Test
    void requestedParameterizedMethodNameYieldsErrorStatus() {
        Assumptions.assumeTrue(ProcessGroup.isSupported());
        SuiteSpec spec = new SuiteSpec("param-select",
                List.of("ar.edu.utn.frc.tup.p4.runner.suite.samples.ParamMethodSelectSample"), List.of("paramMethod"), NORMAL_TIMEOUT);

        SuiteRun run = SuiteRunner.run(spec, workDir, getClasspath());

        assertThat(run.result().status()).isEqualTo(SuiteStatus.ERROR);
    }

    @Test
    void protocolDirectoryLocationWhenTmpdirIsWorkDir() throws Exception {
        String javaCommand = ProcessHandle.current().info().command()
                .orElseGet(() -> System.getProperty("java.home") + "/bin/java");

        ProcessBuilder builder = new ProcessBuilder(
                javaCommand,
                "-Djava.io.tmpdir=" + workDir.toAbsolutePath(),
                "-cp", getClasspath(),
                ProtocolDirectoryProbe.class.getName(),
                workDir.toAbsolutePath().toString()
        );
        builder.redirectErrorStream(true);
        Process process = builder.start();
        String output;
        try (var in = process.getInputStream()) {
            output = new String(in.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
        }
        boolean finished = process.waitFor(15, java.util.concurrent.TimeUnit.SECONDS);

        assertThat(finished).as("probe process completed").isTrue();
        assertThat(process.exitValue())
                .as("probe output: %s", output)
                .isZero();
    }

    @Test
    void suiteRunRecordsCpuPressureAndWallTime() {
        Assumptions.assumeTrue(ProcessGroup.isSupported());
        SuiteSpec spec = new SuiteSpec("fast-metrics",
                List.of("ar.edu.utn.frc.tup.p4.runner.suite.samples.FastSample"), List.of(), NORMAL_TIMEOUT);
        AtomicLong stall = new AtomicLong(100_000L);
        SuiteRun run = SuiteRunner.run(spec, workDir, getClasspath(), ProcessGroup::killAll,
                OptionalLong::empty,
                () -> OptionalLong.of(stall.getAndAdd(50_000L)));

        assertThat(run.result().status()).isEqualTo(SuiteStatus.COMPLETED);
        assertThat(run.result().cpuStallMs()).isEqualTo(50L);
        assertThat(run.result().wallMs()).isNotNull().isGreaterThanOrEqualTo(0L);
    }

    private static SuiteEvents.Verified verifiedWith(SuiteEvents.Rejection rejection, SuiteEvents.Event... events) {
        return new SuiteEvents.Verified(List.of(events), rejection);
    }

    private static final SuiteEvents.Event DISCOVERED = new SuiteEvents.Discovered("a.B", "m");
    private static final SuiteEvents.Event RESULT = new SuiteEvents.Result("a.B", "m", List.of(), "PASSED");
    private static final SuiteEvents.Event FINISHED = new SuiteEvents.Finished();

    @Test
    void aTruncatedStreamCanNeverBeCompletedEvenIfItHoldsEveryEventAndTheExitIsZero() {
        SuiteRun run = SuiteRunner.parseResult("s", verifiedWith(SuiteEvents.Rejection.TRUNCATED,
                DISCOVERED, RESULT, FINISHED), false, 0, false);

        assertThat(run.result().status()).isEqualTo(SuiteStatus.ERROR);
    }

    @Test
    void aForeignTailWithoutTerminatorLeavesNoInvocationsEvenIfTheExitIsZero() throws Exception {
        byte[] key = SuiteEvents.newKey();
        java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
        SuiteEvents.Writer writer = new SuiteEvents.Writer(out, key);
        writer.write(DISCOVERED);
        writer.write(RESULT);
        out.writeBytes("native library noise".getBytes(java.nio.charset.StandardCharsets.UTF_8));

        SuiteEvents.Verified verified = SuiteEvents.readVerified(
                new java.io.ByteArrayInputStream(out.toByteArray()), key, 1024 * 1024, 100);
        SuiteRun run = SuiteRunner.parseResult("s", verified, false, 0, false);

        assertThat(verified.rejection()).isEqualTo(SuiteEvents.Rejection.TRAILING_NOISE);
        assertThat(run.result().status()).isEqualTo(SuiteStatus.ERROR);
        assertThat(run.invocations()).isEmpty();
        assertThat(run.result().discovered()).isEmpty();
    }

    @Test
    void aTruncatedStreamOfATimedOutOrOomSuiteKeepsTheDiscoveredTestsAndTheStatus() {
        SuiteEvents.Verified truncated = verifiedWith(SuiteEvents.Rejection.TRUNCATED, DISCOVERED);

        SuiteRun timeout = SuiteRunner.parseResult("s", truncated, true, null, false);
        SuiteRun oom = SuiteRunner.parseResult("s", truncated, false, 137, true);

        assertThat(timeout.result().status()).isEqualTo(SuiteStatus.TIMEOUT);
        assertThat(timeout.result().discovered()).hasSize(1);
        assertThat(oom.result().status()).isEqualTo(SuiteStatus.OOM);
        assertThat(oom.result().discovered()).hasSize(1);
    }

    @Test
    void anAcceptedStreamStillCompletes() {
        SuiteRun run = SuiteRunner.parseResult("s", verifiedWith(SuiteEvents.Rejection.NONE,
                DISCOVERED, RESULT, FINISHED), false, 0, false);

        assertThat(run.result().status()).isEqualTo(SuiteStatus.COMPLETED);
    }
}
