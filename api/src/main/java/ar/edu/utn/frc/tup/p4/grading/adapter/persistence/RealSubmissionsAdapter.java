package ar.edu.utn.frc.tup.p4.grading.adapter.persistence;

import ar.edu.utn.frc.tup.p4.grading.domain.port.RealSubmissions;
import ar.edu.utn.frc.tup.p4.shared.TestsScope;
import java.util.Objects;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * Persistence adapter implementing {@link RealSubmissions} against
 * {@code grading_job} (HU-10.3-T2).
 */
@Component
public class RealSubmissionsAdapter implements RealSubmissions {

    /** Organization-scoped existence query for real submissions, backed by
     * {@code idx_grading_job_organization_challenge} (V47). */
    private static final String EXISTS_ORGANIZATION_REAL_SUBMISSION_SQL = """
            SELECT EXISTS (
                SELECT 1
                FROM grading_job
                WHERE organization_id = ?
                  AND tests_repo = ?
                  AND tests_path = ?
                  AND is_dry_run = false
            )
            """;

    /** JDBC template used to execute the existence query. */
    private final JdbcTemplate jdbcTemplate;

    /**
     * Creates the adapter with its JDBC template.
     *
     * @param template JDBC template
     */
    public RealSubmissionsAdapter(final JdbcTemplate template) {
        this.jdbcTemplate = Objects.requireNonNull(template, "template");
    }

    /** Checks real submissions inside the requested organization.
     * @param testsRepo tests repository
     * @param testsPath path to grading configuration
     * @param organizationId owning organization
     * @return whether a real submission exists in that organization
     */
    @Override
    public boolean existsFor(final String testsRepo, final String testsPath, final UUID organizationId) {
        final Boolean exists = jdbcTemplate.queryForObject(EXISTS_ORGANIZATION_REAL_SUBMISSION_SQL,
                Boolean.class, organizationId, TestsScope.normalizeRepo(testsRepo), testsPath);
        return Boolean.TRUE.equals(exists);
    }
}
