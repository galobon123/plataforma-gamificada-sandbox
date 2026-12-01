package ar.edu.utn.frc.tup.p4.grading.adapter;

import ar.edu.utn.frc.tup.p4.grading.domain.JenkinsTargetRules;
import ar.edu.utn.frc.tup.p4.grading.domain.target.FieldError;
import ar.edu.utn.frc.tup.p4.grading.domain.target.PipelineTarget;
import ar.edu.utn.frc.tup.p4.grading.domain.target.PipelineTargetKind;
import ar.edu.utn.frc.tup.p4.shared.errors.ApiException;
import ar.edu.utn.frc.tup.p4.shared.errors.ErrorCode;
import ar.edu.utn.frc.tup.p4.shared.errors.FieldErrorCode;
import ar.edu.utn.frc.tup.p4.shared.errors.FieldViolation;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.springframework.http.HttpStatus;

/**
 * Column mapping and validation of JENKINS pipeline targets: {@code base_url}
 * is the controller, {@code workflow} the job, {@code ref} is fixed and
 * {@code repo} is a placeholder that must not carry another value.
 */
public final class JenkinsTargetAdmission {

    /** Fixed {@code repo} of JENKINS targets (mandatory column, unused value). */
    public static final String JENKINS_REPO = "jenkins/jenkins";

    /** Fixed {@code ref} of JENKINS targets. */
    private static final String JENKINS_REF = "-";

    /** Registration rules. */
    private final JenkinsTargetRules rules;

    JenkinsTargetAdmission(final JenkinsTargetRules jenkinsRules) {
        this.rules = jenkinsRules;
    }

    String ref(final PipelineTargetKind kind, final String ref) {
        return kind == PipelineTargetKind.JENKINS ? JENKINS_REF : ref;
    }

    String repo(final PipelineTargetKind kind, final String repo) {
        if (repo != null) {
            return repo;
        }
        if (kind == PipelineTargetKind.JENKINS) {
            return JENKINS_REPO;
        }
        throw missingRepo();
    }

    /**
     * The 422 naming field {@code repo}, shared by create and update.
     *
     * @return the exception to throw when a non-JENKINS target has no repo
     */
    public static ApiException missingRepo() {
        return new ApiException(
                HttpStatus.UNPROCESSABLE_ENTITY,
                ErrorCode.SANDBOX_PIPELINE_TARGET_INVALID,
                "Pipeline target repo is required",
                Map.of(),
                List.of(new FieldViolation("repo", FieldErrorCode.VALIDATION_REQUIRED, Map.of())));
    }

    void validate(final PipelineTarget target) {
        final List<FieldError> errors = new ArrayList<>(rules.validate(
                target.baseUrl(), target.workflow(), target.ref(), target.credentialRef()));
        if (!JENKINS_REPO.equals(target.repo())) {
            errors.add(new FieldError("repo", "JENKINS_REPO_NOT_ALLOWED"));
        }
        if (!errors.isEmpty()) {
            throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, ErrorCode.SANDBOX_PIPELINE_TARGET_INVALID,
                    "Jenkins pipeline target is invalid", null, Map.of("errors", List.copyOf(errors)));
        }
    }
}
