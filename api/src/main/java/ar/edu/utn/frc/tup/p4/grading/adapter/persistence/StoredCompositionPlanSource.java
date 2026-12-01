package ar.edu.utn.frc.tup.p4.grading.adapter.persistence;

import ar.edu.utn.frc.tup.p4.grading.adapter.persistence.GradingJobRepository.CompositionInputsRow;
import ar.edu.utn.frc.tup.p4.grading.domain.composition.CompositionPlan;
import ar.edu.utn.frc.tup.p4.grading.domain.composition.CompositionPlanSource;
import ar.edu.utn.frc.tup.p4.grading.domain.composition.InvalidCompositionPlanException;
import ar.edu.utn.frc.tup.p4.grading.domain.composition.PlanViolation;
import ar.edu.utn.frc.tup.p4.grading.domain.config.GradingConfig;
import ar.edu.utn.frc.tup.p4.grading.domain.config.GradingConfigParser;
import ar.edu.utn.frc.tup.p4.grading.usecase.CompositionPlanReader;

import org.springframework.stereotype.Component;

import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * Production plan source: reads the plan back from the job's persisted inputs, the stored {@code grading_config}
 * ({@code suite_to_component}) and the stored tests tarball ({@code tests/composition-evaluation.json}), with
 * {@link CompositionPlanReader}. A job whose stored config has no {@code suite_to_component} is a v1 job: dispatch
 * already refused an evaluation file without it ({@code COMPOSITION_INCOMPLETE}) and the stored inputs never change,
 * so the tests tarball of a v1 job is not decompressed on every claim and every result.
 */
@Component
public final class StoredCompositionPlanSource implements CompositionPlanSource {

    /** Reads the persisted inputs. */
    private final GradingJobRepository repository;

    /** Rebuilds the config from the stored JSON. */
    private final GradingConfigParser parser;

    /**
     * @param jobs reads the stored grading_config and tests tarball
     * @param configParser rebuilds the grading config without the live catalog
     */
    public StoredCompositionPlanSource(final GradingJobRepository jobs, final GradingConfigParser configParser) {
        this.repository = Objects.requireNonNull(jobs, "jobs");
        this.parser = Objects.requireNonNull(configParser, "configParser");
    }

    @Override
    public Optional<CompositionPlan> planOf(final long jobId) {
        final Optional<CompositionInputsRow> row = repository.findCompositionInputs(jobId);
        if (row.isEmpty()) {
            return Optional.empty();
        }
        final Map<String, String> stacks = ComponentStacksJson.parse(row.get().getComponentStacks());
        final String stored = row.get().getGradingConfig();
        if (stored == null || stored.isBlank()) {
            return noPlan(stacks);
        }
        final GradingConfig config = parser.parseStored(stored);
        if (config.getSuiteToComponent().isEmpty()) {
            return noPlan(stacks);
        }
        return CompositionPlanReader.read(config, row.get().getTestsTarball(), stacks);
    }

    // A job without composition inputs is v1; declared stacks on it are refused, never graded as a console job.
    private static Optional<CompositionPlan> noPlan(final Map<String, String> stacks) {
        if (!stacks.isEmpty()) {
            throw new InvalidCompositionPlanException(PlanViolation.COMPOSITION_REQUIRED);
        }
        return Optional.empty();
    }
}
