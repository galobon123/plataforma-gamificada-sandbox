package ar.edu.utn.frc.tup.p4.grading.usecase;

import ar.edu.utn.frc.tup.p4.TestOrganizationIds;

import ar.edu.utn.frc.tup.p4.authz.OrganizationContext;
import ar.edu.utn.frc.tup.p4.grading.domain.port.ChallengeTargetAssignments;
import ar.edu.utn.frc.tup.p4.grading.domain.port.TargetOptions;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

/**
 * Criterio de aceptacion (HU-10.2, seguimiento de la review del PR #417): el
 * perfil dev no corre Flyway (spring.flyway.enabled=false, ddl-auto=create-drop),
 * asi que la migracion V25 que siembra el destino por defecto nunca se ejecuta.
 * Sin una fila en pipeline_target, crear una ejecucion o un dry-run en dev
 * fallaba con NoPipelineTargetAvailableException al resolver el destino en la
 * creacion del job.
 *
 * <p>data.sql ahora siembra ese destino por defecto; esta prueba levanta el
 * perfil dev real y verifica que el default exista y que resolverlo no lance.
 */
@SpringBootTest
@ActiveProfiles("dev")
class DevProfileDefaultPipelineTargetIntegrationTest {

    @Autowired
    private TargetOptions targetOptions;

    @DynamicPropertySource
    static void quietSchedulers(final DynamicPropertyRegistry registry) {
        registry.add("app.outbox.relay.fixed-delay-ms", () -> "600000");
    }

    @Test
    void devProfileSeedsADefaultPipelineTarget() {
        assertThat(targetOptions.findDefault()).hasValueSatisfying(
                defaultTarget -> assertThat(defaultTarget.active()).isTrue());
    }

    @Test
    void devProfileCanResolveTheTargetAtCreation() {
        final ChallengeTargetAssignments noAssignments = Mockito.mock(ChallengeTargetAssignments.class);
        Mockito.when(noAssignments.find(Mockito.anyString(), Mockito.anyString(), Mockito.any()))
                .thenReturn(java.util.Optional.empty());
        final PipelineTargetResolver resolver = new PipelineTargetResolver(noAssignments, targetOptions,
                Mockito.mock(ar.edu.utn.frc.tup.p4.grading.domain.port.PipelineTargets.class));
        assertThatCode(() -> resolver.targetIdAtCreation("some/repo", "tests",
                TestOrganizationIds.ORGANIZATION_ID))
                .doesNotThrowAnyException();
    }
}
