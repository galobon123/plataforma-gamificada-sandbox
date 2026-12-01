package ar.edu.utn.frc.tup.p4.grading.adapter;

import ar.edu.utn.frc.tup.p4.executions.domain.DraftConfigCheck;
import ar.edu.utn.frc.tup.p4.executions.domain.port.DraftConfigChecker;
import ar.edu.utn.frc.tup.p4.grading.domain.config.GradingConfig;
import ar.edu.utn.frc.tup.p4.grading.domain.config.GradingParseException;
import ar.edu.utn.frc.tup.p4.grading.domain.config.UnsupportedProfileException;
import ar.edu.utn.frc.tup.p4.grading.usecase.ValidateGradingConfig;
import org.springframework.stereotype.Component;

/**
 * Checks a dry-run draft with the same rules as the dispatch (HU-9.2-T3). It
 * hands the verdict to {@code executions} as data, so that context never sees
 * the exceptions of the grading one.
 */
@Component
public final class GradingDraftConfigChecker implements DraftConfigChecker {

    /** The validation the dispatch path runs. */
    private final ValidateGradingConfig validateGradingConfig;

    /**
     * @param useCase the dry validation use case
     */
    public GradingDraftConfigChecker(final ValidateGradingConfig useCase) {
        this.validateGradingConfig = useCase;
    }

    @Override
    public DraftConfigCheck check(final String gradingConfig) {
        try {
            final GradingConfig config = validateGradingConfig.check(gradingConfig);
            return DraftConfigCheck.ok(config.getProfile());
        } catch (final UnsupportedProfileException ex) {
            return DraftConfigCheck.unsupportedProfile(ex.getField(), ex.getSuiteId(), ex.getMessage());
        } catch (final GradingParseException ex) {
            return DraftConfigCheck.invalid(ex.getField(), ex.getSuiteId(), ex.getMessage());
        }
    }
}
