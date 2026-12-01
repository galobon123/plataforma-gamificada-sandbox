package ar.edu.utn.frc.tup.p4.executions.adapter.persistence;

import ar.edu.utn.frc.tup.p4.TestOrganizationIds;

import ar.edu.utn.frc.tup.p4.AbstractPostgresMigrationTest;
import ar.edu.utn.frc.tup.p4.executions.domain.Execution;
import ar.edu.utn.frc.tup.p4.executions.domain.ExecutionIdentity;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Integration test verifying {@link SpringDataExecutionRepository} against PostgreSQL.
 */
@SpringBootTest
@ActiveProfiles("test")
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class SpringDataExecutionRepositoryIntegrationTest extends AbstractPostgresMigrationTest {

    @Autowired
    private SpringDataExecutionRepository repository;

    @DynamicPropertySource
    static void datasourceProperties(final DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", postgres::getJdbcUrl);
        registry.add("spring.datasource.username", postgres::getUsername);
        registry.add("spring.datasource.password", postgres::getPassword);
        registry.add("spring.datasource.driverClassName", () -> "org.postgresql.Driver");
        registry.add("spring.jpa.database-platform",
                () -> "org.hibernate.dialect.PostgreSQLDialect");
        registry.add("spring.jpa.hibernate.ddl-auto", () -> "validate");
        registry.add("spring.jpa.defer-datasource-initialization", () -> "false");
    }

    @Test
    void insertIfAbsentExecutesWithoutOuterTransaction() {
        // #494: insertIfAbsent declares @Transactional so it must succeed bare
        final UUID id = UUID.randomUUID();
        final String idempotencyKey = "bare-tx-" + id;
        final String fingerprint = "fingerprint-" + id;
        final ExecutionIdentity identity = new ExecutionIdentity(
                idempotencyKey,
                "java21-junit",
                "student-494",
                "course-494",
                TestOrganizationIds.ORGANIZATION_ID,
                null,
                null
        );

        final ExecutionEntity execution = ExecutionEntity.fromDomain(
                Execution.createForSource(identity, fingerprint));
        final int inserted = repository.insertIfAbsent(execution);

        assertThat(inserted).isEqualTo(1);
        assertThat(repository.findByIdempotencyKey(idempotencyKey)).isPresent();

        final ExecutionEntity duplicateExecution = ExecutionEntity.fromDomain(
                Execution.createForSource(identity, fingerprint));
        final int duplicate = repository.insertIfAbsent(duplicateExecution);

        assertThat(duplicate).isZero();
    }
}
