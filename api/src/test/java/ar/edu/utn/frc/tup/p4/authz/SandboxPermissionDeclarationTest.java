package ar.edu.utn.frc.tup.p4.authz;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.p4.executions.adapter.controller.DryRunController;
import ar.edu.utn.frc.tup.p4.executions.adapter.controller.DryRunRequest;
import ar.edu.utn.frc.tup.p4.executions.adapter.controller.ExecutionEvidenceController;
import ar.edu.utn.frc.tup.p4.executions.adapter.controller.ExecutionRegradeController;
import ar.edu.utn.frc.tup.p4.executions.adapter.controller.TeacherExecutionsController;
import ar.edu.utn.frc.tup.p4.grading.adapter.controller.stats.ChallengeStatisticsController;
import ar.edu.utn.frc.tup.p4.grading.adapter.controller.config.GradingConfigValidationController;
import ar.edu.utn.frc.tup.p4.grading.adapter.controller.config.ValidateGradingConfigRequest;
import ar.edu.utn.frc.tup.p4.grading.adapter.controller.profile.GradingProfileAdminController;
import ar.edu.utn.frc.tup.p4.grading.adapter.controller.profile.GradingProfileController;
import ar.edu.utn.frc.tup.p4.grading.adapter.controller.target.PipelineTargetAdminController;
import ar.edu.utn.frc.tup.p4.grading.adapter.controller.target.TargetAssignmentController;
import ar.edu.utn.frc.tup.p4.grading.adapter.controller.tool.GradingToolsController;
import ar.edu.utn.frc.tup.p4.grading.adapter.controller.tool.ValidateToolRequest;
import ar.edu.utn.frc.tup.p4.security.RoleProperties;
import java.lang.reflect.Method;
import java.security.Principal;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.springframework.security.core.Authentication;
import ar.edu.utn.frc.tup.p4.grading.adapter.controller.target.PipelineTargetCreateRequest;
import ar.edu.utn.frc.tup.p4.grading.adapter.controller.target.TargetAssignmentRequest;
import java.util.List;

class SandboxPermissionDeclarationTest {
    /** Default role names, as resolved by RoleProperties without overrides. */
    private static final RoleProperties ROLES = new RoleProperties(List.of("PROFESSOR"),
            List.of("ADMIN"));
    /** Legacy role policy the service installs in the starter. */
    private static final LegacyAuthorization LEGACY = new SandboxAuthzConfiguration()
            .sandboxLegacyAuthorization(ROLES);

    @Test
    void declaresCatalogPermissionsForHumanEndpoints() throws Exception {
        assertPermission(DryRunController.class.getMethod("create", DryRunRequest.class, Principal.class),
                "sandbox.dry-run.write");
        assertPermission(DryRunController.class.getMethod("get", String.class, Authentication.class),
                "sandbox.dry-run.read");
        assertPermission(GradingConfigValidationController.class.getMethod("validate", ValidateGradingConfigRequest.class),
                "sandbox.grading-config.read");
        assertPermission(GradingToolsController.class.getMethod("listTools"), "sandbox.grading-config.read");
        assertPermission(GradingToolsController.class.getMethod("validate", ValidateToolRequest.class),
                "sandbox.grading-config.read");
        assertPermission(GradingProfileController.class.getMethod("listActiveProfiles"),
                "sandbox.grading-profile.read");
        assertPermission(GradingProfileAdminController.class.getMethod("listAllProfiles"),
                "sandbox.grading-profile.write");
        assertPermission(PipelineTargetAdminController.class.getMethod("listAll"),
                "sandbox.pipeline-target.read");
        assertPermission(PipelineTargetAdminController.class.getMethod("create",
                PipelineTargetCreateRequest.class,
                jakarta.servlet.http.HttpServletRequest.class), "sandbox.pipeline-target.write");
        assertPermission(TargetAssignmentController.class.getMethod("get", String.class, String.class),
                "sandbox.target-assignment.read");
        assertPermission(TargetAssignmentController.class.getMethod("put",
                TargetAssignmentRequest.class,
                Principal.class), "sandbox.target-assignment.write");
    }

    @Test
    void declaresTheExecutionAndStatisticsPermissions() throws Exception {
        assertPermission(ExecutionEvidenceController.class.getMethod("evidence", String.class),
                "sandbox.execution.read", "teacher", "admin");
        assertPermission(ExecutionRegradeController.class.getMethod("regrade", String.class, String.class,
                Principal.class), "sandbox.execution.regrade", "teacher", "admin");
        assertClassPermission(TeacherExecutionsController.class, "sandbox.execution.read", "teacher", "admin");
        assertClassPermission(ChallengeStatisticsController.class, "sandbox.statistics.read", "teacher");
    }

    private static void assertClassPermission(final Class<?> type, final String expected, final String... legacyRoles) {
        RequirePermission permission = type.getAnnotation(RequirePermission.class);
        assertThat(permission).as(type.toString()).isNotNull();
        assertThat(permission.value()).isEqualTo(expected);
        if (legacyRoles.length > 0) {
            assertThat(permission.legacyRoles()).containsExactlyInAnyOrder(legacyRoles);
            assertThat(LEGACY.allowed(identity(configuredRoleFor(legacyRoles[0])), permission.legacyRoles()))
                    .isTrue();
            assertThat(LEGACY.allowed(identity("STUDENT"), permission.legacyRoles()))
                    .isFalse();
        }
    }

    private static void assertPermission(final Method method, final String expected, final String... legacyRoles) {
        RequirePermission permission = method.getAnnotation(RequirePermission.class);
        assertThat(permission).as(method.toString()).isNotNull();
        assertThat(permission.value()).isEqualTo(expected);
        if (legacyRoles.length > 0) {
            assertThat(permission.legacyRoles()).containsExactlyInAnyOrder(legacyRoles);
            assertThat(LEGACY.allowed(identity(configuredRoleFor(legacyRoles[0])), permission.legacyRoles()))
                    .isTrue();
            assertThat(LEGACY.allowed(identity("STUDENT"), permission.legacyRoles()))
                    .isFalse();
        }
    }

    private static String configuredRoleFor(final String symbolicRole) {
        return "teacher".equals(symbolicRole) ? ROLES.teacher().get(0) : ROLES.admin().get(0);
    }

    private static AuthzIdentity identity(final String role) {
        return new AuthzIdentity(null, null, Set.of(role), false, true, null, null, null);
    }
}
