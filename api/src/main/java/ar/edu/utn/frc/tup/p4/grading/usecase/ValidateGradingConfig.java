package ar.edu.utn.frc.tup.p4.grading.usecase;

import ar.edu.utn.frc.tup.p4.grading.domain.config.GradingCheckReport;
import ar.edu.utn.frc.tup.p4.grading.domain.config.GradingConfig;
import ar.edu.utn.frc.tup.p4.grading.domain.config.GradingConfigChecker;
import ar.edu.utn.frc.tup.p4.grading.domain.config.GradingConfigParser;
import ar.edu.utn.frc.tup.p4.grading.domain.config.GradingConfigRejectedException;
import ar.edu.utn.frc.tup.p4.grading.domain.config.GradingConfigValidator;
import ar.edu.utn.frc.tup.p4.grading.domain.config.GradingParseException;
import ar.edu.utn.frc.tup.p4.grading.domain.config.GradingProfileLimitPolicy;
import ar.edu.utn.frc.tup.p4.shared.validation.DraftConfigSizeValidator;
import java.util.List;
import java.util.Objects;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Validates a draft {@code grading.yml} on the dispatch path, writing nothing.
 */
// HU-8.3-T2: the teacher checks a draft before the dry-run. It runs the same
// parser the dispatch runs (PendingJobStep) and then GradingConfigValidator,
// so whatever passes here also passes the dispatch. It receives no write port
// and caches no profile or limit: the policy reads the catalog on every call.
public final class ValidateGradingConfig {

    /** Largest accepted {@code grading.yml} in UTF-8 bytes, as in the dispatch. */
    public static final int MAX_GRADING_CONFIG_BYTES = DraftConfigSizeValidator.MAX_BYTES;

    /** Logger of the checker drift. */
    private static final Logger LOG = LoggerFactory.getLogger(ValidateGradingConfig.class);

    /** Field of the deprecated image key (HU-8.1-T5). */
    private static final String IMAGE_FIELD = "image";

    /** Code of a key that is accepted but ignored. */
    private static final String DEPRECATED_IGNORED = "DEPRECATED_IGNORED";

    /** The parser bean the dispatch uses. */
    private final GradingConfigParser parser;

    /** Profile and limit policy for the second pass. */
    private final GradingProfileLimitPolicy policy;

    /**
     * @param gradingParser the parser bean the dispatch uses
     * @param limitPolicy the profile and limit policy
     */
    public ValidateGradingConfig(final GradingConfigParser gradingParser,
                                 final GradingProfileLimitPolicy limitPolicy) {
        this.parser = Objects.requireNonNull(gradingParser, "parser");
        this.policy = Objects.requireNonNull(limitPolicy, "policy");
    }

    /**
     * @param yaml the full draft {@code grading.yml}
     * @return the warnings of a valid draft, empty when there are none
     * @throws GradingConfigRejectedException with every error of a rejected draft
     */
    public List<Warning> validate(final String yaml) {
        final GradingConfig config;
        try {
            config = check(yaml);
        } catch (final GradingParseException ex) {
            throw new GradingConfigRejectedException(explain(yaml, ex), ex);
        }
        if (config.getImage() != null) {
            return List.of(new Warning(IMAGE_FIELD, DEPRECATED_IGNORED));
        }
        return List.of();
    }

    // HU-8.3-T3: the checker lists every error. When it finds none, the two
    // copies of the rules drifted apart; GradingConfigCheckerConsistencyTest
    // should have caught it, so the field of the validator is still answered.
    // A failing checker answers the same way: the draft stays a 422.
    private GradingCheckReport explain(final String yaml, final GradingParseException ex) {
        final GradingCheckReport report;
        try {
            report = GradingConfigChecker.check(yaml, policy);
        } catch (final RuntimeException checkerFailure) {
            LOG.warn("grading.yml checker failed on a draft the validator rejected at field={}",
                    ex.getField(), checkerFailure);
            return GradingConfigChecker.unspecified(yaml, ex);
        }
        if (!report.issues().isEmpty()) {
            return report;
        }
        LOG.warn("grading.yml checker drift: the validator rejected field={} and the checker found nothing",
                ex.getField());
        return GradingConfigChecker.unspecified(yaml, ex);
    }

    /**
     * Runs the size cap, the parser and the validator (HU-9.2-T3).
     *
     * @param yaml the full draft {@code grading.yml}
     * @return the validated configuration
     * @throws ar.edu.utn.frc.tup.p4.grading.domain.config.GradingParseException
     *         when the draft is rejected
     */
    public GradingConfig check(final String yaml) {
        DraftConfigSizeValidator.validate(yaml);
        final GradingConfig config = parser.validateAndParse(yaml);
        GradingConfigValidator.validate(config, policy);
        return config;
    }

    /**
     * A key of a valid draft that the Sandbox accepts but does not use.
     *
     * @param field the key of the {@code grading.yml}
     * @param code the stable warning code
     */
    public record Warning(String field, String code) {
    }
}
