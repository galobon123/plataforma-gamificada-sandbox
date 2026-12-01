package ar.edu.utn.frc.tup.p4;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Enforces conventions and uniqueness for Flyway database migrations (Fix #444).
 * Prevents version collisions in develop such as the duplicate V28 migration
 * that occurred between PR #431 and PR #432.
 */
class FlywayMigrationConventionsTest {

    private static final Path MIGRATIONS_DIR = Stream.of(
            "src/main/resources/db/migration",
            "api/src/main/resources/db/migration"
    ).map(Path::of).filter(Files::isDirectory).findFirst().orElseThrow();

    private static final Pattern MIGRATION_FILE_PATTERN = Pattern.compile("^V([0-9]+)__([a-z0-9_]+)\\.sql$");

    @Test
    void noDuplicateMigrationVersionsExist() throws IOException {
        final List<Integer> versions = getMigrationFiles()
                .map(path -> extractVersion(path.getFileName().toString()))
                .toList();

        final Map<Integer, Long> counts = versions.stream()
                .collect(Collectors.groupingBy(v -> v, Collectors.counting()));

        final List<Integer> duplicates = counts.entrySet().stream()
                .filter(e -> e.getValue() > 1)
                .map(Map.Entry::getKey)
                .toList();

        assertThat(duplicates)
                .withFailMessage("Found duplicate Flyway migration versions: %s", duplicates)
                .isEmpty();
    }

    @Test
    void allMigrationFilesFollowNamingPattern() throws IOException {
        final List<String> invalidFiles = getMigrationFiles()
                .map(path -> path.getFileName().toString())
                .filter(name -> !MIGRATION_FILE_PATTERN.matcher(name).matches())
                .toList();

        assertThat(invalidFiles)
                .withFailMessage("Migration files must match pattern V<version>__<description>.sql: %s", invalidFiles)
                .isEmpty();
    }

    @Test
    void migrationVersionsFormContinuousSequence() throws IOException {
        final List<Integer> versions = getMigrationFiles()
                .map(path -> extractVersion(path.getFileName().toString()))
                .sorted()
                .toList();

        assertThat(versions).isNotEmpty();
        final int maxVersion = versions.getLast();
        final List<Integer> expectedSequence = IntStream.rangeClosed(1, maxVersion).boxed().toList();

        assertThat(versions)
                .withFailMessage("Migration versions must form a continuous sequence from 1 to %d", maxVersion)
                .isEqualTo(expectedSequence);
    }

    @Test
    void migrationV28AndV30AreDistinctAndProperlyAssigned() throws IOException {
        final Map<Integer, String> migrationMap = getMigrationFiles()
                .collect(Collectors.toMap(
                        path -> extractVersion(path.getFileName().toString()),
                        path -> path.getFileName().toString()
                ));

        assertThat(migrationMap.get(28))
                .isEqualTo("V28__add_dispatch_retry_to_grading_job.sql");

        assertThat(migrationMap.get(29))
                .isEqualTo("V29__align_java21_runner_digest.sql");

        assertThat(migrationMap.get(30))
                .isEqualTo("V30__update_published_outbox_messages_status.sql");
    }

    @Test
    void v30MigrationContainsIdempotentStatements() throws IOException {
        final Path v30Path = MIGRATIONS_DIR.resolve("V30__update_published_outbox_messages_status.sql");
        final String sql = Files.readString(v30Path);

        assertThat(sql).contains("DROP CONSTRAINT IF EXISTS chk_outbox_messages_status");
        assertThat(sql).contains("CREATE UNIQUE INDEX IF NOT EXISTS uq_outbox_execution_completed_aggregate_type");
    }

    private static Stream<Path> getMigrationFiles() throws IOException {
        return Files.list(MIGRATIONS_DIR)
                .filter(path -> path.getFileName().toString().endsWith(".sql"));
    }

    private static int extractVersion(final String filename) {
        final Matcher matcher = MIGRATION_FILE_PATTERN.matcher(filename);
        if (!matcher.matches()) {
            throw new IllegalArgumentException("Invalid migration filename: " + filename);
        }
        return Integer.parseInt(matcher.group(1));
    }
}
