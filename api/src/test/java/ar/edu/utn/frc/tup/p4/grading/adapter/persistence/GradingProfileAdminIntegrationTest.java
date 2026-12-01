package ar.edu.utn.frc.tup.p4.grading.adapter.persistence;

import ar.edu.utn.frc.tup.p4.grading.GradingProfileFixtures;
import ar.edu.utn.frc.tup.p4.AbstractPostgresMigrationTest;
import ar.edu.utn.frc.tup.p4.grading.adapter.GradingProfileAdminService;
import ar.edu.utn.frc.tup.p4.grading.domain.port.GradingProfileCatalog;
import ar.edu.utn.frc.tup.p4.grading.domain.port.GradingProfileWriter;
import ar.edu.utn.frc.tup.p4.grading.domain.profile.CardSelector;
import ar.edu.utn.frc.tup.p4.grading.domain.profile.CardType;
import ar.edu.utn.frc.tup.p4.grading.domain.profile.GradingProfile;
import ar.edu.utn.frc.tup.p4.shared.errors.ApiException;
import ar.edu.utn.frc.tup.p4.shared.errors.ErrorCode;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.fail;

/**
 * PostgreSQL Testcontainers integration test for grading profile administrative operations.
 */
@SpringBootTest
@ActiveProfiles("test")
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class GradingProfileAdminIntegrationTest extends AbstractPostgresMigrationTest {

    private static final String ID = "pg-admin-test";

    private static final String IMAGE =
            "ghcr.io/test/runner@sha256:1111111111111111111111111111111111111111111111111111111111111111";

    @Autowired
    private GradingProfileAdminService adminService;

    @Autowired
    private GradingProfileCatalog catalog;

    @Autowired
    private GradingProfileWriter writer;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @DynamicPropertySource
    static void datasourceProperties(final DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", postgres::getJdbcUrl);
        registry.add("spring.datasource.username", postgres::getUsername);
        registry.add("spring.datasource.password", postgres::getPassword);
        registry.add("spring.datasource.driverClassName", () -> "org.postgresql.Driver");
        registry.add("spring.jpa.database-platform", () -> "org.hibernate.dialect.PostgreSQLDialect");
        registry.add("spring.jpa.hibernate.ddl-auto", () -> "validate");
        registry.add("spring.jpa.defer-datasource-initialization", () -> "false");
    }

    @BeforeEach
    void cleanTable() {
        jdbcTemplate.update("DELETE FROM grading_profile_audit WHERE profile_id LIKE 'pg-%'");
        jdbcTemplate.update("DELETE FROM grading_profile WHERE id LIKE 'pg-%'");
        SecurityContextHolder.clearContext();
    }

    @Test
    @DisplayName("alta y lectura contra Postgres con ddl-auto=validate")
    void createAndReadAgainstPostgreSql() {
        final GradingProfile profile = aProfile(ID);
        adminService.create(profile);

        final Optional<GradingProfile> found = catalog.find(ID);
        assertThat(found).isPresent();
        assertThat(found.get().id()).isEqualTo(ID);
        assertThat(found.get().displayName()).isEqualTo("Profile pg-admin-test");
        assertThat(found.get().active()).isFalse();
        assertThat(found.get().cpus()).isEqualByComparingTo(new BigDecimal("1.50"));
        assertThat(found.get().timeoutOptionsSec()).containsExactly(30, 60);
        assertThat(found.get().memoryOptionsMb()).containsExactly(256, 512);
        assertThat(found.get().cardTypes()).hasSize(1);
    }

    @Test
    @DisplayName("insertar un id que ya existe falla y no pisa la fila (alta atómica)")
    void insertingAnExistingIdFailsInsteadOfOverwriting() {
        final String id = "pg-insert-once";
        writer.insert(aProfile(id, "1.50"));

        assertThatThrownBy(() -> writer.insert(aProfile(id, "3.00")))
                .isInstanceOf(DataIntegrityViolationException.class);

        final Optional<GradingProfile> found = catalog.find(id);
        assertThat(found).isPresent();
        assertThat(found.get().cpus()).isEqualByComparingTo(new BigDecimal("1.50"));
    }

    @Test
    @DisplayName("guardar sigue actualizando un perfil existente")
    void savingStillUpdatesAnExistingProfile() {
        final String id = "pg-save-update";
        writer.insert(aProfile(id, "1.50"));

        writer.save(aProfile(id, "3.00"));

        final Optional<GradingProfile> found = catalog.find(id);
        assertThat(found).isPresent();
        assertThat(found.get().cpus()).isEqualByComparingTo(new BigDecimal("3.00"));
    }

    @Test
    @DisplayName("dos altas concurrentes del mismo id dejan una fila y un 409")
    void concurrentCreationsLeaveOneRowAndOneConflict() throws Exception {
        final String concurrentId = "pg-concurrent-test";
        final GradingProfile profile = aProfile(concurrentId);

        final CompletableFuture<Void> first = CompletableFuture.runAsync(() -> adminService.create(profile));
        final CompletableFuture<Void> second = CompletableFuture.runAsync(() -> adminService.create(profile));

        int conflictCount = 0;
        int successCount = 0;

        for (final CompletableFuture<Void> future : List.of(first, second)) {
            try {
                future.get();
                successCount++;
            } catch (final ExecutionException e) {
                if (e.getCause() instanceof ApiException apiEx
                        && apiEx.getStatus() == HttpStatus.CONFLICT
                        && apiEx.getCode() == ErrorCode.SANDBOX_PROFILE_ALREADY_EXISTS) {
                    conflictCount++;
                } else {
                    fail("Unexpected exception during concurrent creation", e);
                }
            }
        }

        assertThat(successCount).isEqualTo(1);
        assertThat(conflictCount).isEqualTo(1);

        final Integer rowCount = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM grading_profile WHERE id = ?", Integer.class, concurrentId);
        assertThat(rowCount).isEqualTo(1);
    }

    @Test
    @DisplayName("alta, edición, activación y desactivación guardan auditoría persistente con autor autenticado")
    void auditPersistsOnAllMutationsWithAuthenticatedAuthor() {
        final String adminUser = "admin-juancruz";
        SecurityContextHolder.getContext().setAuthentication(
                new TestingAuthenticationToken(adminUser, "secret", "ROLE_ADMIN"));

        // 1. Alta (create)
        final GradingProfile profile = aProfile(ID);
        adminService.create(profile);

        List<Map<String, Object>> audits = jdbcTemplate.queryForList(
                "SELECT * FROM grading_profile_audit WHERE profile_id = ? ORDER BY id ASC", ID);
        assertThat(audits).hasSize(1);
        final Map<String, Object> createAudit = audits.get(0);
        assertThat(createAudit.get("profile_id")).isEqualTo(ID);
        assertThat(createAudit.get("action")).isEqualTo("CREATE");
        assertThat(createAudit.get("author")).isEqualTo(adminUser);
        assertThat(createAudit.get("before_state")).isNull();
        assertThat(createAudit.get("after_state")).isNotNull();
        assertThat(createAudit.get("after_state").toString()).contains("Profile pg-admin-test");
        assertThat(createAudit.get("created_at")).isNotNull();

        // 2. Edición (update)
        final GradingProfile updated = GradingProfileFixtures.withoutMinimums(
                ID,
                "Profile pg-admin-test Updated",
                false,
                IMAGE,
                null,
                null,
                new BigDecimal("2.00"),
                256,
                30,
                256,
                60,
                512,
                List.of(30, 60),
                List.of(256, 512),
                profile.cardTypes(), null
        );
        adminService.update(ID, updated);

        audits = jdbcTemplate.queryForList(
                "SELECT * FROM grading_profile_audit WHERE profile_id = ? ORDER BY id ASC", ID);
        assertThat(audits).hasSize(2);
        final Map<String, Object> updateAudit = audits.get(1);
        assertThat(updateAudit.get("action")).isEqualTo("UPDATE");
        assertThat(updateAudit.get("author")).isEqualTo(adminUser);
        assertThat(updateAudit.get("before_state")).isNotNull();
        assertThat(updateAudit.get("before_state").toString()).contains("Profile pg-admin-test");
        assertThat(updateAudit.get("after_state")).isNotNull();
        assertThat(updateAudit.get("after_state").toString()).contains("Profile pg-admin-test Updated");

        // 3. Activación (activate)
        adminService.activate(ID);

        audits = jdbcTemplate.queryForList(
                "SELECT * FROM grading_profile_audit WHERE profile_id = ? ORDER BY id ASC", ID);
        assertThat(audits).hasSize(3);
        final Map<String, Object> activateAudit = audits.get(2);
        assertThat(activateAudit.get("action")).isEqualTo("ACTIVATE");
        assertThat(activateAudit.get("author")).isEqualTo(adminUser);
        assertThat(activateAudit.get("before_state").toString()).contains("\"active\": false");
        assertThat(activateAudit.get("after_state").toString()).contains("\"active\": true");

        // Idempotente no agrega auditoría
        adminService.activate(ID);
        assertThat(jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM grading_profile_audit WHERE profile_id = ?", Integer.class, ID))
                .isEqualTo(3);

        // 4. Desactivación (deactivate)
        adminService.deactivate(ID);

        audits = jdbcTemplate.queryForList(
                "SELECT * FROM grading_profile_audit WHERE profile_id = ? ORDER BY id ASC", ID);
        assertThat(audits).hasSize(4);
        final Map<String, Object> deactivateAudit = audits.get(3);
        assertThat(deactivateAudit.get("action")).isEqualTo("DEACTIVATE");
        assertThat(deactivateAudit.get("author")).isEqualTo(adminUser);
        assertThat(deactivateAudit.get("before_state").toString()).contains("\"active\": true");
        assertThat(deactivateAudit.get("after_state").toString()).contains("\"active\": false");

        // Idempotente no agrega auditoría
        adminService.deactivate(ID);
        assertThat(jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM grading_profile_audit WHERE profile_id = ?", Integer.class, ID))
                .isEqualTo(4);
    }

    @Test
    @DisplayName("los snapshots de auditoría no contienen secretos ni credenciales")
    void auditSnapshotsContainNoSecrets() {
        final String adminUser = "admin-user-safe";
        SecurityContextHolder.getContext().setAuthentication(
                new TestingAuthenticationToken(adminUser, "super-secret-password", "ROLE_ADMIN"));

        final String id = "pg-safe-profile";
        adminService.create(aProfile(id));

        final List<Map<String, Object>> audits = jdbcTemplate.queryForList(
                "SELECT before_state, after_state FROM grading_profile_audit WHERE profile_id = ?", id);
        assertThat(audits).hasSize(1);
        final String afterState = audits.get(0).get("after_state").toString();

        assertThat(afterState).doesNotContain("super-secret-password");
        assertThat(afterState).doesNotContain("password");
        assertThat(afterState).doesNotContain("token");
        assertThat(afterState).doesNotContain("Bearer");
        assertThat(afterState).doesNotContain("credential");
        assertThat(afterState).doesNotContain("secret");
    }

    @Test
    @DisplayName("atomicidad: si la transacción falla, se revierte tanto la mutación como la auditoría")
    void auditRollsBackAtomicallyWhenTransactionFails() {
        final String id = "pg-rollback-test";
        final TransactionTemplate tx = new TransactionTemplate(transactionManager);

        assertThatThrownBy(() -> tx.execute(status -> {
            adminService.create(aProfile(id));
            throw new RuntimeException("Simulated error forcing transaction rollback");
        })).isInstanceOf(RuntimeException.class).hasMessageContaining("Simulated error");

        final Integer profileCount = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM grading_profile WHERE id = ?", Integer.class, id);
        assertThat(profileCount).isZero();

        final Integer auditCount = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM grading_profile_audit WHERE profile_id = ?", Integer.class, id);
        assertThat(auditCount).isZero();
    }

    private static GradingProfile aProfile(final String id) {
        return aProfile(id, "1.50");
    }

    private static GradingProfile aProfile(final String id, final String cpus) {
        return GradingProfileFixtures.withoutMinimums(
                id,
                "Profile " + id,
                false,
                IMAGE,
                null,
                null,
                new BigDecimal(cpus),
                128,
                30,
                256,
                60,
                512,
                List.of(30, 60),
                List.of(256, 512),
                List.of(new CardType("class", "Class", List.of(
                        new CardSelector("classes", "Class", "java-binary-name", 1, 1)))), null
        );
    }
}
