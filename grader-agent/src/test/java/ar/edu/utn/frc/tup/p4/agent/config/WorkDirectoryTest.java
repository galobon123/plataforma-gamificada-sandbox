package ar.edu.utn.frc.tup.p4.agent.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileSystemException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** The work directory is mandatory and must already exist (HU-3.2-T3). */
class WorkDirectoryTest {

    private static final String VARIABLE = "GRADER_WORK_DIR";
    private static final Instant NOW = Instant.parse("2026-10-24T12:00:00Z");

    @TempDir
    private Path temp;

    private static Path load(String value) throws AgentConfigException {
        Map<String, String> env = new HashMap<>();
        env.put(VARIABLE, value);
        return WorkDirectory.fromEnvironment(env::get);
    }

    private static void assertRejected(String value) {
        assertThatThrownBy(() -> load(value))
                .isInstanceOf(AgentConfigException.class)
                .hasMessageContaining(VARIABLE);
    }

    @Test
    void anExistingAbsoluteFolderIsAccepted() throws Exception {
        assertThat(load(temp.toString())).isEqualTo(temp);
    }

    @Test
    void aMissingOrBlankValueIsRejected() {
        assertRejected(null);
        assertRejected("   ");
    }

    @Test
    void aRelativePathIsRejected() {
        // The runner binds this path from the host, so it cannot depend on the agent's cwd.
        assertRejected("work");
    }

    @Test
    void aFolderThatDoesNotExistIsRejected() {
        assertRejected(temp.resolve("absent").toString());
    }

    @Test
    void aRegularFileIsRejected() throws IOException {
        assertRejected(Files.createFile(temp.resolve("file")).toString());
    }

    @Test
    void aPathThatIsNotValidIsRejectedNotACrash() {
        assertRejected("/work\u0000dir");
    }

    @Test
    void orphanRunMaxAgeDefaultsToSixtyMinutesWhenUnsetOrBlank() throws AgentConfigException {
        Map<String, String> env = new HashMap<>();
        assertThat(WorkDirectory.orphanRunMaxAgeFromEnvironment(env::get))
                .isEqualTo(Duration.ofMinutes(60));

        env.put(WorkDirectory.ORPHAN_RUN_MAX_AGE_MINUTES_VARIABLE, "   ");
        assertThat(WorkDirectory.orphanRunMaxAgeFromEnvironment(env::get))
                .isEqualTo(Duration.ofMinutes(60));
    }

    @Test
    void orphanRunMaxAgeAcceptsTrimmedPositiveMinutes() throws AgentConfigException {
        Map<String, String> env = Map.of(WorkDirectory.ORPHAN_RUN_MAX_AGE_MINUTES_VARIABLE, " 45 ");
        assertThat(WorkDirectory.orphanRunMaxAgeFromEnvironment(env::get))
                .isEqualTo(Duration.ofMinutes(45));

        Map<String, String> oneMinute = Map.of(WorkDirectory.ORPHAN_RUN_MAX_AGE_MINUTES_VARIABLE, "1");
        assertThat(WorkDirectory.orphanRunMaxAgeFromEnvironment(oneMinute::get))
                .isEqualTo(Duration.ofMinutes(1));
    }

    @Test
    void orphanRunMaxAgeRejectsZeroNegativeNonNumericOverflowAndControlChars() {
        for (String bad : new String[]{"0", "-1", "-60", "abc", "999999999999", "10\n", "10\u0000"}) {
            Map<String, String> env = Map.of(WorkDirectory.ORPHAN_RUN_MAX_AGE_MINUTES_VARIABLE, bad);
            assertThatThrownBy(() -> WorkDirectory.orphanRunMaxAgeFromEnvironment(env::get))
                    .isInstanceOf(AgentConfigException.class)
                    .hasMessageContaining(WorkDirectory.ORPHAN_RUN_MAX_AGE_MINUTES_VARIABLE);
        }
    }

    @Test
    void orphanContainerMaxAgeDefaultsToThirtyMinutesWhenUnsetOrBlank() throws AgentConfigException {
        Map<String, String> env = new HashMap<>();
        assertThat(WorkDirectory.orphanContainerMaxAgeFromEnvironment(env::get))
                .isEqualTo(Duration.ofMinutes(30));

        env.put(WorkDirectory.ORPHAN_CONTAINER_MAX_AGE_MINUTES_VARIABLE, "");
        assertThat(WorkDirectory.orphanContainerMaxAgeFromEnvironment(env::get))
                .isEqualTo(Duration.ofMinutes(30));
    }

    @Test
    void orphanContainerMaxAgeAcceptsTrimmedPositiveMinutes() throws AgentConfigException {
        Map<String, String> env = Map.of(WorkDirectory.ORPHAN_CONTAINER_MAX_AGE_MINUTES_VARIABLE, " 15 ");
        assertThat(WorkDirectory.orphanContainerMaxAgeFromEnvironment(env::get))
                .isEqualTo(Duration.ofMinutes(15));

        Map<String, String> oneMinute = Map.of(WorkDirectory.ORPHAN_CONTAINER_MAX_AGE_MINUTES_VARIABLE, "1");
        assertThat(WorkDirectory.orphanContainerMaxAgeFromEnvironment(oneMinute::get))
                .isEqualTo(Duration.ofMinutes(1));
    }

    @Test
    void orphanContainerMaxAgeRejectsZeroNegativeNonNumericOverflowAndControlChars() {
        for (String bad : new String[]{"0", "-5", "ten", "999999999999", "15\r", "15\u0000"}) {
            Map<String, String> env = Map.of(WorkDirectory.ORPHAN_CONTAINER_MAX_AGE_MINUTES_VARIABLE, bad);
            assertThatThrownBy(() -> WorkDirectory.orphanContainerMaxAgeFromEnvironment(env::get))
                    .isInstanceOf(AgentConfigException.class)
                    .hasMessageContaining(WorkDirectory.ORPHAN_CONTAINER_MAX_AGE_MINUTES_VARIABLE);
        }
    }

    @Test
    void sweepOrphanRunsDeletesOldRunFoldersRecursivelyAndPreservesFreshOrNonRunEntries() throws IOException {
        Path runOldNested = Files.createDirectory(temp.resolve("run-old-nested"));
        Path nestedDir = Files.createDirectories(runOldNested.resolve("input/src"));
        Files.writeString(nestedDir.resolve("Main.java"), "class Main {}");
        Files.writeString(runOldNested.resolve("source.tar"), "tar");
        Files.setLastModifiedTime(runOldNested, FileTime.from(NOW.minus(Duration.ofMinutes(90))));

        Path runExactBoundary = Files.createDirectory(temp.resolve("run-exact-boundary"));
        Files.setLastModifiedTime(runExactBoundary, FileTime.from(NOW.minus(Duration.ofMinutes(60))));

        Path runJustUnder = Files.createDirectory(temp.resolve("run-just-under"));
        Files.setLastModifiedTime(runJustUnder, FileTime.from(NOW.minus(Duration.ofMinutes(60)).plusSeconds(1)));

        Path runFresh = Files.createDirectory(temp.resolve("run-fresh"));
        Files.writeString(runFresh.resolve("keep.txt"), "keep");
        Files.setLastModifiedTime(runFresh, FileTime.from(NOW.minus(Duration.ofMinutes(5))));

        Path otherOldDir = Files.createDirectory(temp.resolve("cache-old"));
        Files.writeString(otherOldDir.resolve("keep.txt"), "keep");
        Files.setLastModifiedTime(otherOldDir, FileTime.from(NOW.minus(Duration.ofMinutes(180))));

        Path runRegularFile = Files.writeString(temp.resolve("run-file.txt"), "not a directory");
        Files.setLastModifiedTime(runRegularFile, FileTime.from(NOW.minus(Duration.ofMinutes(180))));

        ByteArrayOutputStream errBytes = new ByteArrayOutputStream();
        PrintStream err = new PrintStream(errBytes, true, StandardCharsets.UTF_8);

        WorkDirectory.sweepOrphanRuns(temp, Duration.ofMinutes(60), NOW, err);

        assertThat(runOldNested).doesNotExist();
        assertThat(runExactBoundary).doesNotExist();
        assertThat(runJustUnder).exists();
        assertThat(runFresh).exists();
        assertThat(runFresh.resolve("keep.txt")).exists();
        assertThat(otherOldDir).exists();
        assertThat(runRegularFile).exists();
        assertThat(errBytes.toString(StandardCharsets.UTF_8)).isEmpty();
    }

    @Test
    void sweepOrphanRunsNeverFollowsSymlinks() throws IOException {
        Path victim = Files.createDirectory(temp.resolve("victim-target"));
        Path victimFile = Files.writeString(victim.resolve("important.txt"), "do not delete");
        Files.setLastModifiedTime(victim, FileTime.from(NOW.minus(Duration.ofHours(3))));

        Path runWithInnerLink = Files.createDirectory(temp.resolve("run-with-link"));
        try {
            Files.createSymbolicLink(temp.resolve("run-top-symlink"), victim);
            Files.createSymbolicLink(runWithInnerLink.resolve("inner-link"), victim);
        } catch (UnsupportedOperationException | FileSystemException e) {
            // Symbolic link creation requires elevated privileges on some Windows hosts; skip link assertions cleanly.
            return;
        }
        Files.setLastModifiedTime(runWithInnerLink, FileTime.from(NOW.minus(Duration.ofHours(2))));

        ByteArrayOutputStream errBytes = new ByteArrayOutputStream();
        PrintStream err = new PrintStream(errBytes, true, StandardCharsets.UTF_8);

        WorkDirectory.sweepOrphanRuns(temp, Duration.ofMinutes(60), NOW, err);

        assertThat(runWithInnerLink).doesNotExist();
        assertThat(victim).exists();
        assertThat(victimFile).exists();
    }

    @Test
    void sweepOrphanRunsWarnsAndDoesNotThrowWhenWorkDirCannotBeListed() {
        ByteArrayOutputStream errBytes = new ByteArrayOutputStream();
        PrintStream err = new PrintStream(errBytes, true, StandardCharsets.UTF_8);
        Path missing = temp.resolve("does-not-exist-secret-path");

        WorkDirectory.sweepOrphanRuns(missing, Duration.ofMinutes(60), NOW, err);

        String output = errBytes.toString(StandardCharsets.UTF_8);
        assertThat(output)
                .hasLineCount(1)
                .startsWith("grader-agent: warning: could not list work directory for orphan sweep")
                .doesNotContain("does-not-exist-secret-path");
    }

    @Test
    void sweepOrphanRunsRejectsNonPositiveMaxAge() {
        ByteArrayOutputStream errBytes = new ByteArrayOutputStream();
        PrintStream err = new PrintStream(errBytes, true, StandardCharsets.UTF_8);

        assertThatThrownBy(() -> WorkDirectory.sweepOrphanRuns(temp, Duration.ZERO, NOW, err))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> WorkDirectory.sweepOrphanRuns(temp, Duration.ofMinutes(-1), NOW, err))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
