package ar.edu.utn.frc.tup.p4.runner.process;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.nio.file.FileSystemException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * A suite of the student runs in its own process group that is always killed, so nothing the student started is left
 * alive or as a zombie when the suite ends, whether it ended on time or not.
 */
class ProcessGroupTest {

    private static final Duration PATIENCE = Duration.ofSeconds(5);

    private static void requireLinux() {
        Assumptions.assumeTrue(ProcessGroup.isSupported(), "process groups need Linux and setsid");
    }

    private static boolean isRunning(long pid) {
        Path stat = Path.of("/proc", Long.toString(pid), "stat");
        try {
            String line = Files.readString(stat);
            return line.charAt(line.lastIndexOf(')') + 2) != 'Z';
        } catch (IOException e) {
            return false;
        }
    }

    private static void waitUntilGone(long pid) throws Exception {
        long deadline = System.nanoTime() + PATIENCE.toNanos();
        while (isRunning(pid)) {
            if (System.nanoTime() >= deadline) {
                throw new AssertionError("Process " + pid + " did not terminate within " + PATIENCE);
            }
            Thread.sleep(25);
        }
    }

    private static long readPid(Path file) throws Exception {
        long deadline = System.nanoTime() + PATIENCE.toNanos();
        while (System.nanoTime() < deadline) {
            String content = Files.exists(file) ? Files.readString(file).trim() : "";
            if (content.matches("\\d+")) {
                return Long.parseLong(content);
            }
            Thread.sleep(25);
        }
        throw new AssertionError("the script did not write " + file);
    }

    private static long processGroupOf(long pid) throws IOException {
        String stat = Files.readString(Path.of("/proc", Long.toString(pid), "stat"));
        String[] fields = stat.substring(stat.lastIndexOf(')') + 2).split(" ");
        return Long.parseLong(fields[2]);
    }

    @Test
    void signalCommandUsesAnAbsoluteShell() {
        assertThat(ProcessGroup.signalCommand(123))
                .isEqualTo(List.of("/bin/sh", "-c", "kill -KILL -123"));
    }

    /** Waits until the process leads its own group: setsid acts a moment after the process exists. */
    private static void awaitOwnGroup(Process process) throws Exception {
        long deadline = System.nanoTime() + PATIENCE.toNanos();
        while (processGroupOf(process.pid()) != process.pid() && System.nanoTime() < deadline) {
            Thread.sleep(25);
        }
    }

    @Test
    void aStartedProcessLeadsItsOwnProcessGroup() throws Exception {
        requireLinux();
        Process process = ProcessGroup.start(new ProcessBuilder("sleep", "30"));
        try {
            awaitOwnGroup(process);
            assertThat(processGroupOf(process.pid())).isEqualTo(process.pid());
        } finally {
            ProcessGroup.killAll(process);
        }
    }

    @Test
    void killAllEndsTheProcessAndEverythingInItsGroup(@TempDir Path dir) throws Exception {
        requireLinux();
        Path childFile = dir.resolve("child.pid");
        Process process = ProcessGroup.start(
                new ProcessBuilder("sh", "-c", "sleep 30 & echo $! > '" + childFile + "'; wait"));
        long child = readPid(childFile);
        assertThat(isRunning(child)).isTrue();

        boolean gone = ProcessGroup.killAll(process);

        assertThat(gone).isTrue();
        waitUntilGone(child);
        assertThat(isRunning(child)).isFalse();
        assertThat(process.isAlive()).isFalse();
    }

    @Test
    void killAllReachesWhatAProcessThatAlreadyEndedLeftBehind(@TempDir Path dir) throws Exception {
        requireLinux();
        Path childFile = dir.resolve("child.pid");
        Process process = ProcessGroup.start(
                new ProcessBuilder("sh", "-c", "sleep 30 & echo $! > '" + childFile + "'; exit 0"));
        long child = readPid(childFile);
        process.waitFor();
        assertThat(isRunning(child)).as("the orphan is still there when the suite is over").isTrue();

        ProcessGroup.killAll(process);

        waitUntilGone(child);
        assertThat(isRunning(child)).isFalse();
    }

    @Test
    void killAllReachesAChildThatStartedItsOwnSession(@TempDir Path dir) throws Exception {
        requireLinux();
        Path childFile = dir.resolve("child.pid");
        Process process = ProcessGroup.start(
                new ProcessBuilder("sh", "-c", "setsid sleep 30 & echo $! > '" + childFile + "'; wait"));
        long child = readPid(childFile);
        assertThat(processGroupOf(child)).as("it left the group of the suite").isNotEqualTo(process.pid());

        ProcessGroup.killAll(process);

        waitUntilGone(child);
        assertThat(isRunning(child)).isFalse();
    }

    @Test
    void killAllOnAProcessThatLeftNothingIsHarmless() throws Exception {
        requireLinux();
        Process process = ProcessGroup.start(new ProcessBuilder("true"));
        process.waitFor();

        int[] calls = {0};
        ProcessGroup.SignalLauncher countingLauncher = group -> {
            calls[0]++;
            return ProcessGroup.DEFAULT_LAUNCHER.start(group);
        };

        assertThat(ProcessGroup.killAll(process, countingLauncher)).isTrue();
        assertThat(calls[0]).as("no signal sent when group is empty").isZero();
        assertThat(ProcessGroup.hasGroupMembers(process)).isFalse();
        assertThat(ProcessGroup.killAll(process, countingLauncher)).as("and again").isTrue();
    }

    @Test
    void killAllReturnsFalseWhenSignalCommandFailsToStart() throws Exception {
        requireLinux();
        Process process = ProcessGroup.start(new ProcessBuilder("sleep", "30"));
        ProcessGroup.SignalLauncher failingLauncher = group -> {
            throw new IOException("command not found");
        };
        try {
            assertThat(ProcessGroup.killAll(process, failingLauncher)).isFalse();
        } finally {
            ProcessGroup.killAll(process);
        }
    }

    @Test
    void killAllReturnsFalseAndDestroysHungSignalCommand(@TempDir Path dir) throws Exception {
        requireLinux();
        Path pidFile = dir.resolve("hung.pid");
        Process process = ProcessGroup.start(new ProcessBuilder("sleep", "30"));
        ProcessGroup.SignalLauncher hungLauncher = group ->
                new ProcessBuilder("sh", "-c", "echo $$ > '" + pidFile + "'; sleep 30").start();
        long start = System.nanoTime();
        try {
            boolean result = ProcessGroup.killAll(process, hungLauncher, Duration.ofMillis(300));
            long elapsedMillis = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);
            assertThat(result).isFalse();
            assertThat(elapsedMillis).as("killAll timed out well under 5 seconds").isLessThan(2500);

            long hungPid = readPid(pidFile);
            waitUntilGone(hungPid);
            assertThat(isRunning(hungPid)).isFalse();
        } finally {
            ProcessGroup.killAll(process);
        }
    }

    @Test
    void killAllReturnsFalseWhenSignalCommandExitsWithAnErrorWhileMembersAreAlive() throws Exception {
        requireLinux();
        Process process = ProcessGroup.start(new ProcessBuilder("sleep", "30"));
        ProcessGroup.SignalLauncher errorLauncher = group ->
                new ProcessBuilder("sh", "-c", "exit 1").start();

        try {
            assertThat(ProcessGroup.killAll(process, errorLauncher)).isFalse();
        } finally {
            ProcessGroup.killAll(process);
        }
    }

    @Test
    void killAllReturnsFalseWhenSignalCommandExitsWithAnErrorAndGroupIsNotEmpty() throws Exception {
        requireLinux();
        Process process = ProcessGroup.start(new ProcessBuilder("sleep", "30"));
        ProcessGroup.SignalLauncher failingLauncher = group ->
                new ProcessBuilder("sh", "-c", "exit 7").start();
        try {
            assertThat(ProcessGroup.killAll(process, failingLauncher)).isFalse();
        } finally {
            ProcessGroup.killAll(process);
        }
    }

    @Test
    void killAllReturnsTrueWhenSignalCommandExitsWithAnErrorButGroupIsAlreadyEmpty(@TempDir Path dir) throws Exception {
        requireLinux();
        Path childFile = dir.resolve("child.pid");
        Process process = ProcessGroup.start(
                new ProcessBuilder("sh", "-c", "sleep 30 & echo $! > '" + childFile + "'; exit 0"));
        long child = readPid(childFile);
        process.waitFor();

        ProcessGroup.SignalLauncher errorLauncher = group ->
                new ProcessBuilder("sh", "-c", "kill -KILL -" + group + "; exit 7").start();

        assertThat(ProcessGroup.killAll(process, errorLauncher)).isTrue();
        waitUntilGone(child);
    }

    @Test
    void theStartedProcessKeepsItsWorkingDirectoryEnvironmentAndArguments(@TempDir Path dir) throws Exception {
        requireLinux();
        Path out = dir.resolve("out.txt");
        ProcessBuilder builder = new ProcessBuilder("sh", "-c", "pwd > '" + out + "'; echo \"$GREETING $1\" >> '"
                + out + "'", "sh", "world")
                .directory(dir.toFile());
        builder.environment().put("GREETING", "hello");

        Process process = ProcessGroup.start(builder);
        process.waitFor();

        assertThat(Files.readAllLines(out)).hasSize(2).last().isEqualTo("hello world");
        ProcessGroup.killAll(process);
    }

    @Test
    void startRefusesWhereProcessGroupsAreNotAvailable() {
        Assumptions.assumeFalse(ProcessGroup.isSupported(), "this system has process groups");

        assertThatThrownBy(() -> ProcessGroup.start(new ProcessBuilder("sleep", "1")))
                .isInstanceOf(UnsupportedOperationException.class);
    }

    /** A process that ended and was collected: only its pid, which may have been given to somebody else since. */
    private static final class EndedProcess extends Process {

        private final long pid;

        private EndedProcess(long pid) {
            this.pid = pid;
        }

        @Override
        public long pid() {
            return pid;
        }

        @Override
        public boolean isAlive() {
            return false;
        }

        @Override
        public java.io.OutputStream getOutputStream() {
            return java.io.OutputStream.nullOutputStream();
        }

        @Override
        public java.io.InputStream getInputStream() {
            return java.io.InputStream.nullInputStream();
        }

        @Override
        public java.io.InputStream getErrorStream() {
            return java.io.InputStream.nullInputStream();
        }

        @Override
        public int waitFor() {
            return 0;
        }

        @Override
        public int exitValue() {
            return 0;
        }

        @Override
        public void destroy() {
        }
    }

    @Test
    void aLeaderPidThatSomebodyElseNowHasIsNotOurGroup() throws Exception {
        requireLinux();
        // A real group whose leader is alive and is not the process we ask about: it stands for a pid that was freed
        // when our leader ended and was given to a new process that leads a group of its own.
        Process stranger = ProcessGroup.start(new ProcessBuilder("sh", "-c", "sleep 30 & sleep 30"));
        try {
            // Without this wait the control fails under load: right after start the leader is not yet in its group.
            awaitOwnGroup(stranger);
            assertThat(ProcessGroup.hasGroupMembers(stranger)).as("control: a live leader leads its group").isTrue();

            assertThat(ProcessGroup.hasGroupMembers(new EndedProcess(stranger.pid()))).isFalse();
        } finally {
            ProcessGroup.killAll(stranger);
        }
    }

    @Test
    void orphansOfAnEndedLeaderStillCountAsMembers(@TempDir Path dir) throws Exception {
        requireLinux();
        Path childFile = dir.resolve("child.pid");
        Process process = ProcessGroup.start(
                new ProcessBuilder("sh", "-c", "sleep 30 & echo $! > '" + childFile + "'; exit 0"));
        try {
            readPid(childFile);
            process.waitFor();

            assertThat(ProcessGroup.hasGroupMembers(process)).isTrue();
        } finally {
            ProcessGroup.killAll(process);
        }
    }

    @Test
    void anInterruptedKillAllWaitsForTheSignalCommandToFinish(@TempDir Path dir) throws Exception {
        requireLinux();
        Path childFile = dir.resolve("child.pid");
        Path signalDone = dir.resolve("signal.done");
        Process process = ProcessGroup.start(
                new ProcessBuilder("sh", "-c", "sleep 30 & echo $! > '" + childFile + "'; exit 0"));
        long child = readPid(childFile);
        process.waitFor();

        // The signal command is slow and really kills the group; the file proves it ran to its end.
        ProcessGroup.SignalLauncher slowLauncher = group -> new ProcessBuilder("sh", "-c",
                "sleep 0.5; kill -KILL -" + group + "; touch '" + signalDone + "'").start();

        Thread testThread = Thread.currentThread();
        Thread interrupter = new Thread(() -> {
            try {
                Thread.sleep(100);
            } catch (InterruptedException e) {
                return;
            }
            testThread.interrupt();
        });
        interrupter.start();

        try {
            assertThatThrownBy(() -> ProcessGroup.killAll(process, slowLauncher))
                    .isInstanceOf(InterruptedException.class)
                    .hasMessageContaining("group signal sent: true");
        } finally {
            Thread.interrupted(); // clear the flag the interruption left
            interrupter.join();
        }

        assertThat(signalDone).as("the signal command was not cut short by the interruption").exists();
        waitUntilGone(child);
    }

    @Test
    void startDoesNotMutateTheCallerBuilder() throws Exception {
        requireLinux();
        ProcessBuilder builder = new ProcessBuilder("true");

        Process first = ProcessGroup.start(builder);
        Process second = ProcessGroup.start(builder);

        assertThat(first.waitFor()).isZero();
        assertThat(second.waitFor()).isZero();
        assertThat(builder.command()).containsExactly("true");
    }

    @Test
    void setsidLocationIsResolvedCorrectly(@TempDir Path tempDir) throws Exception {
        Path relativeDir = Path.of("target", "relative-setsid-probe");
        Path relativeSetsid = relativeDir.resolve("setsid");
        try {
            Files.createDirectories(relativeDir);
            Files.createFile(relativeSetsid);
            relativeSetsid.toFile().setExecutable(true);

            assertThat(ProcessGroup.findSetsid("target/relative-setsid-probe", List.of())).isEmpty();

            Path absoluteDir = tempDir.resolve("bin");
            Files.createDirectories(absoluteDir);
            Path absoluteSetsid = absoluteDir.resolve("setsid");
            Files.createFile(absoluteSetsid);
            absoluteSetsid.toFile().setExecutable(true);

            assertThat(ProcessGroup.findSetsid(absoluteDir.toString(), List.of())).contains(absoluteSetsid);

            Path fixedDir = tempDir.resolve("fixed");
            Files.createDirectories(fixedDir);
            Path fixedSetsid = fixedDir.resolve("setsid");
            Files.createFile(fixedSetsid);
            fixedSetsid.toFile().setExecutable(true);

            assertThat(ProcessGroup.findSetsid(absoluteDir.toString(), List.of(fixedSetsid))).contains(fixedSetsid);
        } finally {
            Files.deleteIfExists(relativeSetsid);
            Files.deleteIfExists(relativeDir);
        }
    }

    @Test
    void isMemberReturnsTrueForRunningProcessInSameGroup(@TempDir Path tempDir) throws Exception {
        Path entry = tempDir.resolve("100");
        Files.createDirectories(entry);
        Files.writeString(entry.resolve("stat"), "100 (test) S 1 456 456");

        assertThat(ProcessGroup.isMember(entry, 456, false)).isTrue();
    }

    @Test
    void isMemberReturnsFalseForZombieProcessInSameGroup(@TempDir Path tempDir) throws Exception {
        Path entry = tempDir.resolve("101");
        Files.createDirectories(entry);
        Files.writeString(entry.resolve("stat"), "101 (test) Z 1 456 456");

        assertThat(ProcessGroup.isMember(entry, 456, false)).isFalse();
    }

    @Test
    void isMemberReturnsFalseForProcessInDifferentGroup(@TempDir Path tempDir) throws Exception {
        Path entry = tempDir.resolve("102");
        Files.createDirectories(entry);
        Files.writeString(entry.resolve("stat"), "102 (test) S 1 789 789");

        assertThat(ProcessGroup.isMember(entry, 456, false)).isFalse();
    }

    @Test
    void isMemberReturnsFalseForEmptyStatFile(@TempDir Path tempDir) throws Exception {
        Path entry = tempDir.resolve("103");
        Files.createDirectories(entry);
        Files.writeString(entry.resolve("stat"), "");

        assertThat(ProcessGroup.isMember(entry, 456, false)).isFalse();
    }

    @Test
    void isMemberReturnsFalseForStatFileWithoutClosingParenthesis(@TempDir Path tempDir) throws Exception {
        Path entry = tempDir.resolve("104");
        Files.createDirectories(entry);
        Files.writeString(entry.resolve("stat"), "104 test S 1 456 456");

        assertThat(ProcessGroup.isMember(entry, 456, false)).isFalse();
    }

    @Test
    void isMemberReturnsTrueForNonNumericPgrp(@TempDir Path tempDir) throws Exception {
        Path entry = tempDir.resolve("105");
        Files.createDirectories(entry);
        Files.writeString(entry.resolve("stat"), "105 (test) S 1 notanumber 456");

        assertThat(ProcessGroup.isMember(entry, 456, false)).isTrue();
    }

    @Test
    void isMemberReturnsFalseForDirectoryWithoutStatFile(@TempDir Path tempDir) throws Exception {
        Path entry = tempDir.resolve("106");
        Files.createDirectories(entry);

        assertThat(ProcessGroup.isMember(entry, 456, false)).isFalse();
    }

    @Test
    void isMemberReturnsTrueForCommandNameWithSpacesAndParentheses(@TempDir Path tempDir) throws Exception {
        Path entry = tempDir.resolve("123");
        Files.createDirectories(entry);
        Files.writeString(entry.resolve("stat"), "123 (we ird) x) S 1 456 456 0");

        assertThat(ProcessGroup.isMember(entry, 456, false)).isTrue();
    }

    @Test
    void isMemberReturnsFalseWhenLeaderPidMayBeReusedAndEntryEqualsGroup(@TempDir Path tempDir) throws Exception {
        Path entry = tempDir.resolve("456");
        Files.createDirectories(entry);
        Files.writeString(entry.resolve("stat"), "456 (test) S 1 456 456");

        assertThat(ProcessGroup.isMember(entry, 456, true)).isFalse();
    }

    @Test
    void isMemberReturnsTrueWhenLeaderPidIsNotReusedAndEntryEqualsGroup(@TempDir Path tempDir) throws Exception {
        Path entry = tempDir.resolve("456");
        Files.createDirectories(entry);
        Files.writeString(entry.resolve("stat"), "456 (test) S 1 456 456");

        assertThat(ProcessGroup.isMember(entry, 456, false)).isTrue();
    }

    @Test
    void isMemberAfterReadFailureReturnsFalseOnlyForNoSuchProcess() {
        assertThat(ProcessGroup.isMemberAfterReadFailure(
                new FileSystemException("file", "other", "No such process"))).isFalse();
        assertThat(ProcessGroup.isMemberAfterReadFailure(
                new FileSystemException("file", "other", "Is a directory"))).isTrue();
        assertThat(ProcessGroup.isMemberAfterReadFailure(
                new FileSystemException("file", "other", null))).isTrue();
        assertThat(ProcessGroup.isMemberAfterReadFailure(
                new FileSystemException("file", "other", "Permission denied"))).isTrue();
    }

    @Test
    void isMemberReturnsTrueWhenStatIsADirectory(@TempDir Path tempDir) throws Exception {
        Path entry = tempDir.resolve("200");
        Files.createDirectories(entry.resolve("stat"));

        assertThat(ProcessGroup.isMember(entry, 456, false)).isTrue();
    }
}
