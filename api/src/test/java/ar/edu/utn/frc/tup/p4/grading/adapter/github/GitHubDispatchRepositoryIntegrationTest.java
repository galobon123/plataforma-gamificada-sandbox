package ar.edu.utn.frc.tup.p4.grading.adapter.github;

import ar.edu.utn.frc.tup.p4.AbstractPostgresMigrationTest;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import static org.assertj.core.api.Assertions.assertThat;

/** The dispatch record against a real Postgres: the repo is stored with the run id (issue #560). */
class GitHubDispatchRepositoryIntegrationTest extends AbstractPostgresMigrationTest {

    private static JdbcTemplate jdbc;
    private static GitHubDispatchRepository repository;

    @BeforeAll
    static void init() {
        jdbc = new JdbcTemplate(new DriverManagerDataSource(
                postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword()));
        repository = new GitHubDispatchRepository(jdbc);
    }

    @BeforeEach
    void clean() {
        jdbc.update("DELETE FROM github_dispatches");
    }

    @Test
    void aFreshRowHasNoRunIdAndNoRepo() {
        repository.insertIfAbsent("1");

        assertThat(repository.findRunId("1")).isEmpty();
        assertThat(repository.findRepo("1")).isEmpty();
    }

    @Test
    void saveRunIdRecordsTheRepoTheJobWasDispatchedOn() {
        repository.insertIfAbsent("2");

        repository.saveRunId("2", "888", "old-owner/old-repo");

        assertThat(repository.findRunId("2")).contains("888");
        assertThat(repository.findRepo("2")).contains("old-owner/old-repo");
    }

    @Test
    void aRowThatPredatesTheColumnHasNoRepo() {
        jdbc.update("INSERT INTO github_dispatches (job_id, workflow_run_id) VALUES ('3', '999')");

        assertThat(repository.findRunId("3")).contains("999");
        assertThat(repository.findRepo("3")).isEmpty();
    }

    @Test
    void findRepoOfAnUnknownJobIsEmpty() {
        assertThat(repository.findRepo("404")).isEmpty();
    }
}
