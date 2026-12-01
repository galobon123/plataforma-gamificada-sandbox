package ar.edu.utn.frc.tup.p4.grading.adapter;

import ar.edu.utn.frc.tup.p4.grading.domain.port.GradingJobClaims;
import ar.edu.utn.frc.tup.p4.grading.usecase.BuildGradingManifest;
import ar.edu.utn.frc.tup.p4.grading.usecase.ClaimGradingJob;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class GradingClaimConfigurationTest {

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withUserConfiguration(GradingClaimConfiguration.class)
            .withBean(BuildGradingManifest.class, () -> mock(BuildGradingManifest.class))
            .withBean(GradingJobClaims.class, () -> mock(GradingJobClaims.class))
            .withBean(Clock.class, () -> Clock.fixed(Instant.EPOCH, ZoneOffset.UTC));

    @Test
    void buildsTheClaimUseCaseFromItsCollaborators() {
        runner.run(ctx -> assertThat(ctx).hasNotFailed().hasSingleBean(ClaimGradingJob.class));
    }
}
