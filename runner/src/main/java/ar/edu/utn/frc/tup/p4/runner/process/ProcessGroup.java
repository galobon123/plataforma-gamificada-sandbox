package ar.edu.utn.frc.tup.p4.runner.process;

import java.io.File;
import java.io.IOException;
import java.nio.file.FileSystemException;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * Runs the JVM of a suite as the leader of its own process group and ends everything it started (HU-4.3-T6).
 *
 * <p>The student's code can start processes, and some outlive the one that started them. If they stayed alive, the
 * next suite would share the container with them and the run would end with the student's processes running. So the
 * suite is started with {@code setsid} (its pid is then its process group) and, when it is over, {@link #killAll}
 * kills the whole group whether the suite ended on time or not, even if the leader is already gone. A child that
 * started its own session escapes the group, so the descendants are listed before the group is killed and killed too.
 * What escapes even that (a double fork) is for the container to stop: the agent starts it with {@code --init} and a
 * limit on the number of processes.
 */
@SuppressWarnings("PMD.CommentSize")
public final class ProcessGroup {

    /** Where {@code setsid} usually is. */
    private static final List<Path> SETSID_LOCATIONS = List.of(Path.of("/usr/bin/setsid"), Path.of("/bin/setsid"));

    /** The {@code setsid} found once, at class loading: a fixed location first, then the absolute entries of PATH. */
    private static final Optional<Path> SETSID = findSetsid(System.getenv("PATH"), SETSID_LOCATIONS);

    /** The state letter of a process that ended and was not yet reaped. */
    private static final String ZOMBIE_STATE = "Z";

    /** The reason Linux gives when a process ends while its {@code stat} is being read. */
    private static final String NO_SUCH_PROCESS = "No such process";

    /** Pattern to match numeric process ID directories in {@code /proc}. */
    private static final Pattern DIGITS_PATTERN = Pattern.compile("\\d+");

    /** How long to wait for something that was killed to be gone. */
    private static final long GONE_SECONDS = 5;

    /** How long to wait after a failed signal command to re-check if the group became empty. */
    private static final long RECHECK_TIMEOUT_MS = 500;

    /** Interval between re-checks of group membership after a failed signal command. */
    private static final long RECHECK_INTERVAL_MS = 20;

    /** The shell that runs the signal command: an absolute path, so an entry of {@code PATH} cannot replace it. */
    static final String SHELL = "/bin/sh";

    /** The real signal command: {@code kill -KILL -<group>} run by the shell. */
    static final SignalLauncher DEFAULT_LAUNCHER = group ->
            new ProcessBuilder(signalCommand(group))
                    .redirectErrorStream(true)
                    .redirectOutput(ProcessBuilder.Redirect.DISCARD)
                    .start();

    private ProcessGroup() {
    }

    /** Starts the command that signals a process group; a seam so tests can replace the real {@code kill}. */
    @FunctionalInterface
    interface SignalLauncher {

        /**
         * Starts the signal command for a group.
         *
         * @param group the process group id
         * @return the started command
         * @throws IOException if the command cannot be started
         */
        Process start(long group) throws IOException;
    }

    /**
     * The command that sends SIGKILL to a whole process group.
     *
     * @param group the process group id
     * @return the command and its arguments
     */
    static List<String> signalCommand(long group) {
        return List.of(SHELL, "-c", "kill -KILL -" + group);
    }

    /**
     * Whether process groups are available here: Linux with {@code setsid}.
     *
     * @return {@code true} if {@link #start} can be used
     */
    public static boolean isSupported() {
        return System.getProperty("os.name").toLowerCase(Locale.ROOT).contains("linux") && SETSID.isPresent()
                && Files.isExecutable(Path.of(SHELL));
    }

    /**
     * Starts a process as the leader of a new process group.
     *
     * @param builder what to run; its working directory, environment and redirections are kept
     * @return the started process, whose pid is also the id of its group
     * @throws UnsupportedOperationException if process groups are not available
     * @throws IOException                   if the process cannot be started
     */
    public static Process start(ProcessBuilder builder) throws IOException {
        Path setsid = SETSID.orElseThrow(
                () -> new UnsupportedOperationException("process groups need Linux and setsid"));
        List<String> command = new ArrayList<>();
        command.add(setsid.toString());
        command.addAll(builder.command());
        ProcessBuilder newBuilder = new ProcessBuilder(command);
        if (builder.directory() != null) {
            newBuilder.directory(builder.directory());
        }
        newBuilder.environment().clear();
        newBuilder.environment().putAll(builder.environment());
        newBuilder.redirectInput(builder.redirectInput());
        newBuilder.redirectOutput(builder.redirectOutput());
        newBuilder.redirectError(builder.redirectError());
        newBuilder.redirectErrorStream(builder.redirectErrorStream());
        return newBuilder.start();
    }

    /**
     * Kills everything the process started and the process itself, and waits for it to be gone. It can be called after
     * the process ended: what it left behind in its group is killed anyway. Calling it again is harmless.
     *
     * @param process a process started with {@link #start}
     * @return {@code true} if the group signal was sent and the leader is gone within a few seconds;
     *         {@code false} if the signal could not be sent or the leader is not gone
     * @throws InterruptedException if the wait is interrupted
     */
    public static boolean killAll(Process process) throws InterruptedException {
        return killAll(process, DEFAULT_LAUNCHER);
    }

    static boolean killAll(Process process, SignalLauncher launcher) throws InterruptedException {
        return killAll(process, launcher, Duration.ofSeconds(GONE_SECONDS));
    }

    /**
     * Kills everything the process started and the process itself with a configurable signal command timeout limit.
     *
     * @param process  a process started with {@link #start}
     * @param launcher the command launcher to use
     * @param limit    how long to wait for the signal command to finish
     * @return {@code true} if the group signal was sent and the leader is gone; {@code false} otherwise
     * @throws InterruptedException if the wait is interrupted
     */
    static boolean killAll(Process process, SignalLauncher launcher, Duration limit) throws InterruptedException {
        List<ProcessHandle> descendants = process.descendants().toList();
        boolean groupSignalled;
        try {
            groupSignalled = killGroup(process, launcher, limit);
        } finally {
            // Also when the wait for the signal is interrupted: nothing may be left alive.
            descendants.forEach(ProcessHandle::destroyForcibly);
            process.destroyForcibly();
        }
        boolean gone = process.waitFor(GONE_SECONDS, TimeUnit.SECONDS);
        if (Thread.interrupted()) {
            throw new InterruptedException("killAll interrupted while waiting; group signal sent: " + groupSignalled);
        }
        return groupSignalled && gone;
    }

    /**
     * Finds {@code setsid}: a fixed location first, then the absolute entries of {@code PATH} (an empty or relative
     * entry would be resolved against the current directory, so it is ignored).
     *
     * @param pathEnv        the value of the {@code PATH} variable, or {@code null}
     * @param fixedLocations the usual places of the executable
     * @return the executable, if found
     */
    static Optional<Path> findSetsid(String pathEnv, List<Path> fixedLocations) {
        Optional<Path> fixed = fixedLocations.stream().filter(Files::isExecutable).findFirst();
        if (fixed.isPresent() || pathEnv == null) {
            return fixed;
        }
        return Stream.of(pathEnv.split(File.pathSeparator))
                .map(ProcessGroup::absolutePathOrNull)
                .filter(Objects::nonNull)
                .map(dir -> dir.resolve("setsid"))
                .filter(Files::isExecutable)
                .findFirst();
    }

    private static Path absolutePathOrNull(String entry) {
        try {
            Path path = entry.isEmpty() ? null : Path.of(entry);
            return path != null && path.isAbsolute() ? path : null;
        } catch (InvalidPathException e) {
            return null;
        }
    }

    /**
     * Sends SIGKILL to every process of the group; there is nothing to do when the group no longer exists. The
     * form {@code kill -KILL -<pgid>} is the one the {@code dash} of Debian images accepts (it has no {@code --}).
     *
     * @param process  the process that leads the group
     * @param launcher the command launcher to use for testing
     * @param limit    how long to wait for the signal command to finish
     * @return {@code true} if the signal command ran and succeeded, or if the group died on its own;
     *         {@code false} if it failed or could not start
     */
    private static boolean killGroup(Process process, SignalLauncher launcher, Duration limit) {
        if (!hasGroupMembers(process)) {
            return true;
        }
        long group = process.pid();
        try {
            Process kill = launcher.start(group);
            try {
                long deadline = System.nanoTime() + limit.toNanos();
                boolean interrupted = Thread.interrupted();
                try {
                    while (true) {
                        long remaining = deadline - System.nanoTime();
                        if (remaining <= 0) {
                            return false;
                        }
                        try {
                            if (kill.waitFor(remaining, TimeUnit.NANOSECONDS)) {
                                return kill.exitValue() == 0 || recheckHasNoGroupMembers(process);
                            }
                        } catch (InterruptedException e) {
                            interrupted = true;
                        }
                    }
                } finally {
                    if (interrupted) {
                        Thread.currentThread().interrupt();
                    }
                }
            } finally {
                kill.destroyForcibly(); // a signal command that hangs must not outlive this call
            }
        } catch (IOException e) {
            // The group could not be signalled; the descendants and the process itself are still killed.
            return false;
        }
    }

    /**
     * Polls whether the process group has become empty within a timeout window after a non-zero signal exit.
     *
     * @param process the process leading the group
     * @return {@code true} if the group has no members before the timeout; {@code false} otherwise
     */
    static boolean recheckHasNoGroupMembers(Process process) {
        long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(RECHECK_TIMEOUT_MS);
        do {
            if (!hasGroupMembers(process)) {
                return true;
            }
            try {
                Thread.sleep(RECHECK_INTERVAL_MS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            }
        } while (System.nanoTime() < deadline);
        return !hasGroupMembers(process);
    }

    /**
     * Tells whether anything alive is left in the group of a process.
     *
     * <p>When the leader ended and was collected, its pid is free and may belong to a new process, which is not ours.
     * Linux never gives out a pid number that is still the pid, tgid, pgid or sid of any live task, so when our leader
     * has been collected ({@code !process.isAlive()}) and a {@code /proc/<pid>} entry for that number exists, the number
     * was reused and no process of ours can still be in that group, so {@code hasGroupMembers} returns {@code false}
     * immediately. If {@code /proc/<pid>} does not exist, it keeps looking for orphans with {@code pgrp == pid}.
     *
     * @param process the process that leads the group
     * @return {@code true} if a process of the group is alive, or if that cannot be told (so the kill is attempted)
     */
    static boolean hasGroupMembers(Process process) {
        long group = process.pid();
        boolean leaderPidMayBeReused = !process.isAlive();
        if (leaderPidMayBeReused && Files.exists(Path.of("/proc", Long.toString(group)))) {
            return false;
        }
        try (Stream<Path> stream = Files.list(Path.of("/proc"))) {
            return stream.filter(p -> DIGITS_PATTERN.matcher(p.getFileName().toString()).matches())
                    .anyMatch(p -> isMember(p, group, leaderPidMayBeReused));
        } catch (IOException e) {
            // If /proc cannot be read, assume it has members so the kill command is still attempted
            return true;
        }
    }

    /**
     * Tells whether a process is a live member of a group. A process that vanishes while it is read is not; any other
     * failure to read it counts as a member, because killing a group that is already empty does no harm.
     *
     * @param entry                the {@code /proc} entry of the process
     * @param group                the id of the group
     * @param leaderPidMayBeReused whether the leader ended and was collected, so its pid may be somebody else's
     * @return {@code true} if the process is alive and in the group, or if that cannot be told
     */
    static boolean isMember(Path entry, long group, boolean leaderPidMayBeReused) {
        if (leaderPidMayBeReused && entry.getFileName().toString().equals(Long.toString(group))) {
            return false;
        }
        try {
            String stat = Files.readString(entry.resolve("stat"));
            int end = stat.lastIndexOf(')');
            if (end < 0) {
                return false; // the file was empty: the process is going away
            }
            String[] fields = stat.substring(end + 2).split(" ");
            // a zombie is not a real member: there is nothing left to kill
            return !ZOMBIE_STATE.equals(fields[0]) && Long.parseLong(fields[2]) == group;
        } catch (NoSuchFileException e) {
            return false; // vanished before it was opened
        } catch (FileSystemException e) {
            return isMemberAfterReadFailure(e);
        } catch (IOException | RuntimeException e) {
            return true;
        }
    }

    /**
     * Determines whether a process should still be considered a member when reading its {@code stat} fails with a
     * {@link FileSystemException}.
     *
     * @param e the exception thrown when reading stat
     * @return {@code true} if it should be treated as a member (conservative); {@code false} if the process vanished
     */
    static boolean isMemberAfterReadFailure(FileSystemException e) {
        return !NO_SUCH_PROCESS.equals(e.getReason());
    }
}
