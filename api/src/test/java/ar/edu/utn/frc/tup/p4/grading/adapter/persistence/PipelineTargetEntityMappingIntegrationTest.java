package ar.edu.utn.frc.tup.p4.grading.adapter.persistence;

import ar.edu.utn.frc.tup.p4.AbstractPostgresMigrationTest;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Verifies {@link PipelineTargetEntity} mapping against PostgreSQL with {@code ddl-auto=validate}.
 */
@SpringBootTest
@ActiveProfiles("test")
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class PipelineTargetEntityMappingIntegrationTest extends AbstractPostgresMigrationTest {

    @Autowired
    private PipelineTargetJpaRepository repository;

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
    void findAllReturnsSeededDefaultTarget() {
        final List<PipelineTargetEntity> targets = repository.findAll();

        assertThat(targets).hasSize(1);
        final PipelineTargetEntity seed = targets.getFirst();
        assertThat(seed.getId()).isNotNull();
        assertThat(seed.getName()).isEqualTo("GitHub Actions (default)");
        assertThat(seed.getKind()).isEqualTo("GITHUB_ACTIONS");
        // The V25 seed is the destination GitHub Actions jobs are dispatched to (HU-10.1-T1).
        assertThat(seed.getRepo()).isEqualTo("usuario-demo/tpi-grading-pipeline");
        assertThat(seed.getWorkflow()).isEqualTo("grade.yml");
        assertThat(seed.getRef()).isEqualTo("main");
        assertThat(seed.getBaseUrl()).isNull();
        assertThat(seed.getCredentialRef()).isEqualTo("env:GITHUB_ACTIONS_TOKEN");
        assertThat(seed.getOidcRepositoryId()).isNull();
        assertThat(seed.getOidcRepositoryOwnerId()).isNull();
        assertThat(seed.isActive()).isTrue();
        assertThat(seed.isDefaultTarget()).isTrue();
        assertThat(seed.getCreatedAt()).isNotNull();
        assertThat(seed.getUpdatedAt()).isNotNull();
        assertThat(seed.getUpdatedBy()).isNull();
    }

    @Test
    void savesAndReadsNewJenkinsTargetApplyingDefaults() {
        final PipelineTargetEntity entity = new PipelineTargetEntity();
        entity.setName("Jenkins Staging");
        entity.setKind("JENKINS");
        entity.setRepo("utn-frc/tpi-jenkins-pipeline");
        entity.setWorkflow("grading/Jenkinsfile");
        entity.setBaseUrl("https://jenkins.example.edu");
        entity.setCredentialRef("env:JENKINS_API_TOKEN");
        entity.setUpdatedAt(Instant.parse("2026-10-19T12:00:00Z"));

        final PipelineTargetEntity saved = repository.saveAndFlush(entity);
        try {
            final PipelineTargetEntity reloaded = repository.findById(saved.getId()).orElseThrow();
            assertThat(reloaded.getName()).isEqualTo("Jenkins Staging");
            assertThat(reloaded.getKind()).isEqualTo("JENKINS");
            assertThat(reloaded.getRepo()).isEqualTo("utn-frc/tpi-jenkins-pipeline");
            assertThat(reloaded.getWorkflow()).isEqualTo("grading/Jenkinsfile");
            assertThat(reloaded.getRef()).isEqualTo("main");
            assertThat(reloaded.getBaseUrl()).isEqualTo("https://jenkins.example.edu");
            assertThat(reloaded.getCredentialRef()).isEqualTo("env:JENKINS_API_TOKEN");
            assertThat(reloaded.isActive()).isTrue();
            assertThat(reloaded.isDefaultTarget()).isFalse();
            assertThat(reloaded.getUpdatedAt()).isNotNull();
        } finally {
            repository.deleteById(saved.getId());
            repository.flush();
        }
    }

    @Test
    void updateKeepsTheTimestampStampedByTheCaller() {
        final PipelineTargetEntity entity = new PipelineTargetEntity();
        entity.setName("Jenkins Clocked");
        entity.setKind("JENKINS");
        entity.setRepo("utn-frc/tpi-jenkins-pipeline");
        entity.setWorkflow("grading/Jenkinsfile");
        entity.setBaseUrl("https://jenkins.example.edu");
        entity.setCredentialRef("env:JENKINS_API_TOKEN");
        entity.setUpdatedAt(Instant.parse("2026-10-19T12:00:00Z"));
        final PipelineTargetEntity saved = repository.saveAndFlush(entity);
        try {
            assertThat(saved.getCreatedAt()).isNotNull();
            saved.setActive(false);
            saved.setUpdatedAt(Instant.parse("2026-10-20T08:30:00Z"));
            repository.saveAndFlush(saved);

            final PipelineTargetEntity reloaded = repository.findById(saved.getId()).orElseThrow();
            assertThat(reloaded.getUpdatedAt()).isEqualTo(Instant.parse("2026-10-20T08:30:00Z"));
        } finally {
            repository.deleteById(saved.getId());
            repository.flush();
        }
    }

    @Test
    void clearDefaultTargetExecutesWithoutOuterTransaction() {
        // #494: verify that clearDefaultTarget opens its own transaction and succeeds bare
        final PipelineTargetEntity initialDefault = repository.findByDefaultTargetTrue().orElse(null);
        try {
            repository.clearDefaultTarget();
            assertThat(repository.findByDefaultTargetTrue()).isEmpty();
        } finally {
            if (initialDefault != null) {
                initialDefault.setDefaultTarget(true);
                repository.saveAndFlush(initialDefault);
            }
        }
    }
}
