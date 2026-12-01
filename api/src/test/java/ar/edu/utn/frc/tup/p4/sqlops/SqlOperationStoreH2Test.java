package ar.edu.utn.frc.tup.p4.sqlops;

import ar.edu.utn.frc.tup.p4.sqlops.adapter.persistence.JdbcSqlOperationStore;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import static org.assertj.core.api.Assertions.assertThat;

/** Guards that the H2 test schema accepts the claim query written for PostgreSQL. */
class SqlOperationStoreH2Test {
    private static final String IMAGE = "fixture/sql@sha256:" + "a".repeat(64);

    @Test
    void claimWorksOnTheH2TestSchema() {
        var source = new org.springframework.jdbc.datasource.DriverManagerDataSource(
                "jdbc:h2:mem:sql_store_h2_" + UUID.randomUUID() + ";MODE=PostgreSQL;DB_CLOSE_DELAY=-1", "sa", "");
        new org.springframework.jdbc.datasource.init.ResourceDatabasePopulator(
                new org.springframework.core.io.ClassPathResource("sql-operations-h2.sql")).execute(source);
        var ddl = new JdbcTemplate(source);
        // H2 2.4 rejects every insert against the CHECK on state; the claim query is what this test exercises.
        ddl.queryForList("SELECT CONSTRAINT_NAME FROM INFORMATION_SCHEMA.TABLE_CONSTRAINTS WHERE TABLE_NAME = 'SQL_OPERATION'"
                + " AND CONSTRAINT_TYPE = 'CHECK'", String.class).forEach(name ->
                ddl.execute("ALTER TABLE sql_operation DROP CONSTRAINT \"" + name + "\""));
        var store = new JdbcSqlOperationStore(new JdbcTemplate(source), new DataSourceTransactionManager(source));
        var input = SqlOperationFixtures.input(UUID.randomUUID());
        store.admit("practical", input, IMAGE, 2);

        assertThat(store.claim(UUID.randomUUID(), Instant.now().plusSeconds(90), IMAGE)).isPresent();
        assertThat(store.claim(UUID.randomUUID(), Instant.now().plusSeconds(90), IMAGE)).isEmpty();
    }
}
