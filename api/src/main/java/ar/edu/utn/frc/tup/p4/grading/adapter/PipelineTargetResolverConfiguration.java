package ar.edu.utn.frc.tup.p4.grading.adapter;

import ar.edu.utn.frc.tup.p4.grading.domain.port.ChallengeTargetAssignments;
import ar.edu.utn.frc.tup.p4.grading.domain.port.PipelineTargets;
import ar.edu.utn.frc.tup.p4.grading.domain.port.TargetOptions;
import ar.edu.utn.frc.tup.p4.grading.usecase.PipelineTargetResolver;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Wires the target resolver the job creation needs (HU-10.2-T1). It sits out
 * of {@link PendingJobStepConfiguration} because the insert runs whatever the
 * coordinator flag says: a job is born with the destination it will use.
 */
@Configuration
public class PipelineTargetResolverConfiguration {

    /**
     * @param assignments the challenge assignments port
     * @param options the target options port
     * @param targets the pipeline targets port
     * @return the resolver the insert and the dispatch share
     */
    @Bean
    public PipelineTargetResolver pipelineTargetResolver(final ChallengeTargetAssignments assignments,
                                                         final TargetOptions options,
                                                         final PipelineTargets targets) {
        return new PipelineTargetResolver(assignments, options, targets);
    }
}
