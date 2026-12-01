package ar.edu.utn.frc.tup.p4.agent.config;

import java.io.IOException;
import java.io.PrintStream;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.function.Function;
import java.util.stream.Stream;

/**
 * The folder where the runs are laid out. The runner container binds it from
 * the host's Docker daemon, so the workflow mounts it into the agent at the
 * same path as on the host; a folder of the agent alone would bind empty.
 */
public final class WorkDirectory {

    /** Variable with the folder. */
    public static final String VARIABLE = "GRADER_WORK_DIR";

    /** Variable with the minimum age in minutes to sweep orphan {@code run-*} folders. */
    public static final String ORPHAN_RUN_MAX_AGE_MINUTES_VARIABLE = "GRADER_ORPHAN_RUN_MAX_AGE_MINUTES";

    /** Variable with the minimum age in minutes to sweep orphan {@code grader-*} containers. */
    public static final String ORPHAN_CONTAINER_MAX_AGE_MINUTES_VARIABLE = "GRADER_ORPHAN_CONTAINER_MAX_AGE_MINUTES";

    /** Default minimum age (60 minutes) before an orphan {@code run-*} folder is swept. */
    private static final long DEFAULT_ORPHAN_RUN_MINUTES = 60L;

    /** Default minimum age (30 minutes) before a stopped {@code grader-*} container is swept. */
    private static final long DEFAULT_ORPHAN_CONTAINER_MINUTES = 30L;

    /** Default minimum age before an orphan {@code run-*} folder is swept. */
    public static final Duration DEFAULT_ORPHAN_RUN_MAX_AGE = Duration.ofMinutes(DEFAULT_ORPHAN_RUN_MINUTES);

    /** Default minimum age before a stopped {@code grader-*} container is swept. */
    public static final Duration DEFAULT_ORPHAN_CONTAINER_MAX_AGE = Duration.ofMinutes(DEFAULT_ORPHAN_CONTAINER_MINUTES);

    /** Prefix of per-run temporary directories created by {@code SourceArchive}. */
    private static final String RUN_PREFIX = "run-";

    private WorkDirectory() {
    }

    /**
     * Reads the work directory from the environment.
     *
     * @param env the environment, by variable name
     * @return the folder, absolute and existing
     * @throws AgentConfigException if unset, relative or not a folder
     */
    public static Path fromEnvironment(Function<String, String> env) throws AgentConfigException {
        String raw = Environment.required(env, VARIABLE);
        Path folder;
        try {
            folder = Path.of(raw);
        } catch (InvalidPathException e) {
            throw new AgentConfigException(VARIABLE + " is not a valid path", e);
        }
        if (!folder.isAbsolute()) {
            throw new AgentConfigException(VARIABLE + " must be an absolute path");
        }
        if (!Files.isDirectory(folder)) {
            throw new AgentConfigException(VARIABLE + " must be an existing folder");
        }
        return folder;
    }

    /**
     * Reads the minimum age for sweeping orphan {@code run-*} folders from the environment.
     *
     * @param env the environment, by variable name
     * @return the configured positive duration, or {@link #DEFAULT_ORPHAN_RUN_MAX_AGE} when unset
     * @throws AgentConfigException if set to a non-positive, non-integer, or control-character value
     */
    public static Duration orphanRunMaxAgeFromEnvironment(Function<String, String> env) throws AgentConfigException {
        return positiveMinutesOrDefault(env, ORPHAN_RUN_MAX_AGE_MINUTES_VARIABLE, DEFAULT_ORPHAN_RUN_MAX_AGE);
    }

    /**
     * Reads the minimum age for sweeping orphan {@code grader-*} containers from the environment.
     *
     * @param env the environment, by variable name
     * @return the configured positive duration, or {@link #DEFAULT_ORPHAN_CONTAINER_MAX_AGE} when unset
     * @throws AgentConfigException if set to a non-positive, non-integer, or control-character value
     */
    public static Duration orphanContainerMaxAgeFromEnvironment(Function<String, String> env)
            throws AgentConfigException {
        return positiveMinutesOrDefault(env, ORPHAN_CONTAINER_MAX_AGE_MINUTES_VARIABLE,
                DEFAULT_ORPHAN_CONTAINER_MAX_AGE);
    }

    /**
     * Removes direct child directories of {@code workDir} matching {@code run-*} whose last modified time is at least
     * {@code maxAge} older than {@code now}. Never follows symbolic links and never throws on I/O failures.
     *
     * @param workDir the work directory containing {@code run-*} folders
     * @param maxAge  the minimum age required for deletion
     * @param now     the reference timestamp
     * @param err     the stream where non-fatal warnings are written
     */
    public static void sweepOrphanRuns(Path workDir, Duration maxAge, Instant now, PrintStream err) {
        Objects.requireNonNull(workDir, "workDir");
        Objects.requireNonNull(maxAge, "maxAge");
        Objects.requireNonNull(now, "now");
        Objects.requireNonNull(err, "err");
        if (maxAge.isZero() || maxAge.isNegative()) {
            throw new IllegalArgumentException("maxAge must be positive");
        }
        List<Path> candidates;
        try (Stream<Path> entries = Files.list(workDir)) {
            candidates = entries.toList();
        } catch (IOException e) {
            err.println("grader-agent: warning: could not list work directory for orphan sweep ("
                    + e.getClass().getSimpleName() + ")");
            return;
        }
        for (Path entry : candidates) {
            if (isRemovableOrphanRun(entry, maxAge, now, err)) {
                deleteRunDirectory(entry, err);
            }
        }
    }

    private static Duration positiveMinutesOrDefault(Function<String, String> env, String variable,
            Duration defaultValue) throws AgentConfigException {
        String raw = env.apply(variable);
        if (raw == null || raw.isBlank()) {
            return defaultValue;
        }
        String stripped = raw.strip();
        if (raw.chars().anyMatch(Character::isISOControl)) {
            throw new AgentConfigException(variable + " has control characters");
        }
        int minutes;
        try {
            minutes = Integer.parseInt(stripped);
        } catch (NumberFormatException e) {
            throw new AgentConfigException(variable + " must be a positive integer", e);
        }
        if (minutes <= 0) {
            throw new AgentConfigException(variable + " must be greater than zero");
        }
        return Duration.ofMinutes(minutes);
    }

    private static boolean isRemovableOrphanRun(Path entry, Duration maxAge, Instant now, PrintStream err) {
        Path name = entry.getFileName();
        if (name == null || !name.toString().startsWith(RUN_PREFIX)) {
            return false;
        }
        if (!Files.isDirectory(entry, LinkOption.NOFOLLOW_LINKS)) {
            return false;
        }
        try {
            Instant modified = Files.getLastModifiedTime(entry, LinkOption.NOFOLLOW_LINKS).toInstant();
            return !Duration.between(modified, now).minus(maxAge).isNegative();
        } catch (IOException e) {
            err.println("grader-agent: warning: could not inspect orphan run directory ("
                    + e.getClass().getSimpleName() + ")");
            return false;
        }
    }

    private static void deleteRunDirectory(Path dir, PrintStream err) {
        try {
            Files.walkFileTree(dir, new SimpleFileVisitor<>() {
                @Override
                public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) throws IOException {
                    Files.deleteIfExists(file);
                    return FileVisitResult.CONTINUE;
                }

                @Override
                public FileVisitResult postVisitDirectory(Path directory, IOException exc) throws IOException {
                    if (exc != null) {
                        throw exc;
                    }
                    Files.deleteIfExists(directory);
                    return FileVisitResult.CONTINUE;
                }
            });
        } catch (IOException e) {
            err.println("grader-agent: warning: could not remove orphan run directory ("
                    + e.getClass().getSimpleName() + ")");
        }
    }
}
