package ar.edu.utn.frc.tup.p4;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Keeps the integration tests on one PostgreSQL version, one container per JVM
 * and one {@code migrate()}: the image and the container live in
 * {@link AbstractPostgresTest}, the migration in
 * {@link AbstractPostgresMigrationTest}. A new test that pins its own image,
 * starts its own container or copies the Flyway boilerplate fails here
 * instead of drifting from production.
 */
class PostgresTestConventionsTest {

    /** Resolves from the module directory (Maven) and from the repository root (IDE). */
    private static final Path TEST_SOURCES = Stream.of("src/test/java", "api/src/test/java")
            .map(Path::of).filter(Files::isDirectory).findFirst().orElseThrow();

    private static final String CONTAINER_DECLARATION = "new PostgreSQLContainer";

    private static final Pattern PINNED_IMAGE = Pattern.compile("postgres:[0-9]");

    private static final String MIGRATE_METHOD = "static void migrate";

    /** Test sources that legitimately keep a migrate-like method, with the reason. */
    private static final Map<String, String> MIGRATE_ALLOWLIST = Map.of(
            "V27PipelineTargetOnGradingJobMigrationIntegrationTest.java",
            "stages the schema at V26 with Flyway.target, inserts legacy rows and then migrates to latest",
            "V33AddRunnerImageToGradingJobMigrationIntegrationTest.java",
            "stages the schema at V32 with Flyway.target, inserts legacy rows and then migrates to latest",
            "V41GradingProfileMemoryFloorMigrationIntegrationTest.java",
            "stages the schema at V40 with Flyway.target, inserts legacy rows and then migrates to latest",
            "GradingJobEvaluationRefMigrationIntegrationTest.java",
            "stages the schema at V42 with Flyway.target, inserts a legacy row and then migrates to latest",
            "DryRunChallengeLimitIntegrationTest.java",
            "needs a dedicated database name and credentials (sandbox_db / sandbox_app), not the base defaults",
            "GradingJobComponentStacksMigrationIntegrationTest.java",
            "stages the schema at V51 with Flyway.target, inserts a legacy row and then migrates to latest");

    /** Test sources that legitimately keep their own container, with the reason. */
    private static final Map<String, String> CONTAINER_ALLOWLIST = Map.of(
            "ReadinessBehaviorIntegrationTest.java",
            "stops its container to test readiness, which would kill the shared one",
            "DryRunChallengeLimitIntegrationTest.java",
            "needs a dedicated database name and credentials (sandbox_db / sandbox_app), not the shared defaults");

    private static final String BASE = "AbstractPostgresTest.java";

    private static final String MIGRATION_BASE = "AbstractPostgresMigrationTest.java";

    private static final String SELF = "PostgresTestConventionsTest.java";

    @Test
    void onlyTheBaseClassPinsAPostgresImage() throws IOException {
        assertThat(offenders(PINNED_IMAGE.asPredicate(), BASE, List.of())).isEmpty();
    }

    @Test
    void onlyTheBaseClassAndTheAllowlistDeclareMigrate() throws IOException {
        assertThat(offenders(l -> l.contains(MIGRATE_METHOD), MIGRATION_BASE, List.copyOf(MIGRATE_ALLOWLIST.keySet())))
                .isEmpty();
    }

    @Test
    void onlyTheBaseClassAndTheAllowlistDeclareAContainer() throws IOException {
        assertThat(offenders(l -> l.contains(CONTAINER_DECLARATION), BASE,
                List.copyOf(CONTAINER_ALLOWLIST.keySet()))).isEmpty();
    }

    @Test
    void everyContainerAllowlistEntryStillNeedsItsOwnContainer() throws IOException {
        for (final String name : CONTAINER_ALLOWLIST.keySet()) {
            assertThat(Files.readString(find(name))).as(name + ": " + CONTAINER_ALLOWLIST.get(name))
                    .contains(CONTAINER_DECLARATION);
        }
    }

    @Test
    void everyAllowlistEntryStillDeclaresMigrate() throws IOException {
        for (final String name : MIGRATE_ALLOWLIST.keySet()) {
            final Path file = find(name);
            assertThat(Files.readString(file)).as(name + ": " + MIGRATE_ALLOWLIST.get(name))
                    .contains(MIGRATE_METHOD);
        }
    }

    private static List<String> offenders(
            final Predicate<String> match, final String allowedBase, final List<String> allowed)
            throws IOException {
        try (Stream<Path> files = Files.walk(TEST_SOURCES)) {
            return files.filter(f -> f.toString().endsWith(".java"))
                    .filter(f -> !f.getFileName().toString().equals(allowedBase))
                    .filter(f -> !f.getFileName().toString().equals(SELF))
                    .filter(f -> !allowed.contains(f.getFileName().toString()))
                    .filter(f -> hasMatch(f, match))
                    .map(Path::toString)
                    .sorted()
                    .collect(Collectors.toList());
        }
    }

    private static boolean hasMatch(final Path file, final Predicate<String> match) {
        try (Stream<String> lines = Files.lines(file)) {
            return lines.anyMatch(match);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static Path find(final String name) throws IOException {
        try (Stream<Path> files = Files.walk(TEST_SOURCES)) {
            return files.filter(f -> f.getFileName().toString().equals(name)).findFirst().orElseThrow();
        }
    }
}
