package ar.edu.utn.frc.tup.p4.grading.adapter;

import ar.edu.utn.frc.tup.p4.grading.domain.port.GradingJobWriter;
import ar.edu.utn.frc.tup.p4.grading.domain.port.GradingPipeline;
import ar.edu.utn.frc.tup.p4.grading.domain.port.PipelineTargets;
import ar.edu.utn.frc.tup.p4.grading.usecase.JobRunningTimeoutStep;
import ar.edu.utn.frc.tup.p4.grading.usecase.JobTimeoutStep;
import ar.edu.utn.frc.tup.p4.grading.usecase.PipelineRouter;
import ar.edu.utn.frc.tup.p4.grading.usecase.PipelineTargetResolver;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.Clock;
import java.util.List;

/**
 * Wires the job timeout steps when the coordinator is enabled (HU-2.4-T1, HU-2.4-T2).
 */
@Configuration
@ConditionalOnProperty(name = "app.grading.coordinator.enabled", havingValue = "true")
@EnableConfigurationProperties(GradingCoordinatorProperties.class)
public class JobTimeoutConfiguration {

    /**
     * @param pipelines every registered CI adapter
     * @param targets registered execution destinations
     * @return the registry that routes dispatch and cancel by destination
     */
    @Bean
    public PipelineRouter pipelineRouter(final List<GradingPipeline> pipelines,
                                         final PipelineTargets targets) {
        return new PipelineRouter(pipelines, targets);
    }

    /**
     * @param writer persists the outcome
     * @param router cancels the CI run on the CI that took the job
     * @param resolver finds the target of the other CI for the one redispatch
     * @param clock time source for transitions
     * @return the step run for each timed-out dispatched job
     */
    @Bean
    public JobTimeoutStep jobTimeoutStep(final GradingJobWriter writer,
                                         final PipelineRouter router,
                                         final PipelineTargetResolver resolver,
                                         final Clock clock) {
        return new JobTimeoutStep(writer, router, resolver, clock);
    }

    /**
     * @param writer persists the outcome
     * @param router cancels the CI run on the CI that took the job
     * @param clock time source for transitions
     * @return the step run for each timed-out running job
     */
    @Bean
    public JobRunningTimeoutStep jobRunningTimeoutStep(final GradingJobWriter writer,
                                                       final PipelineRouter router,
                                                       final Clock clock) {
        return new JobRunningTimeoutStep(writer, router, clock);
    }
}
