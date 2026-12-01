package ar.edu.utn.frc.tup.p4.grading.adapter;

import ar.edu.utn.frc.tup.p4.grading.adapter.controller.target.TargetAssignmentResponse;
import ar.edu.utn.frc.tup.p4.grading.adapter.controller.target.TargetOptionResponse;
import ar.edu.utn.frc.tup.p4.authz.OrganizationContext;
import ar.edu.utn.frc.tup.p4.grading.domain.AssignmentLockedException;
import ar.edu.utn.frc.tup.p4.grading.domain.ChallengeTargetAssignment;
import ar.edu.utn.frc.tup.p4.grading.domain.NoDefaultPipelineTargetException;
import ar.edu.utn.frc.tup.p4.grading.domain.TargetNotAssignableException;
import ar.edu.utn.frc.tup.p4.grading.domain.TargetOption;
import ar.edu.utn.frc.tup.p4.grading.domain.port.ChallengeTargetAssignments;
import ar.edu.utn.frc.tup.p4.grading.domain.port.RealSubmissions;
import ar.edu.utn.frc.tup.p4.grading.domain.port.TargetOptions;
import ar.edu.utn.frc.tup.p4.shared.TestsScope;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.util.UUID;

/**
 * Application service resolving pipeline target assignment state for a
 * {@code (tests_repo, tests_path)} challenge tuple (HU-10.3-T2, HU-10.3-T3).
 */
@Service
public class TargetAssignmentService {

    /** Class logger. */
    private static final Logger LOG = LoggerFactory.getLogger(TargetAssignmentService.class);

    /** Lock reason reported when at least one real submission exists. */
    public static final String LOCK_REASON_EXISTING_REAL_SUBMISSIONS =
            "EXISTING_REAL_SUBMISSIONS";

    /** Read port for pipeline target options. */
    private final TargetOptions targetOptions;

    /** Port for reading and mutating challenge target assignments. */
    private final ChallengeTargetAssignments assignments;

    /** Port for checking whether real submissions exist for a tuple. */
    private final RealSubmissions realSubmissions;

    /** Resolves the organization owning each challenge assignment. */
    private final OrganizationContext organizationContext;

    /** Creates the service with organization-scoped persistence access.
     * @param optionsPort read port for target options
     * @param assignmentsPort port for challenge target assignments
     * @param submissionsPort port for real-submission lock checks
     * @param orgContext organization context resolver
     */
    @Autowired
    public TargetAssignmentService(final TargetOptions optionsPort, final ChallengeTargetAssignments assignmentsPort,
                                   final RealSubmissions submissionsPort, final OrganizationContext orgContext) {
        this.targetOptions = Objects.requireNonNull(optionsPort, "optionsPort");
        this.assignments = Objects.requireNonNull(assignmentsPort, "assignmentsPort");
        this.realSubmissions = Objects.requireNonNull(submissionsPort, "submissionsPort");
        this.organizationContext = Objects.requireNonNull(orgContext, "orgContext");
    }

    /**
     * Resolves the current target assignment view for a challenge tuple.
     *
     * @param rawTestsRepo repository of the tests in {@code owner/repo} format (any capitalization)
     * @param testsPath relative path to {@code grading.yml} in the repo
     * @return current target assignment response
     */
    @Transactional(readOnly = true)
    public TargetAssignmentResponse get(
            final String rawTestsRepo, final String testsPath) {
        final String testsRepo = TestsScope.normalizeRepo(rawTestsRepo);
        final UUID organizationId = organizationContext.currentOrganizationId();
        final List<TargetOption> activeTargets = targetOptions.findActiveOrderedById();
        final Optional<ChallengeTargetAssignment> assignment =
                assignments.find(testsRepo, testsPath, organizationId);

        final List<TargetOptionResponse> availableTargets =
                resolveAvailableTargets(activeTargets, assignment);
        final Long assignedTargetId = assignment
                .map(ChallengeTargetAssignment::pipelineTargetId)
                .orElse(null);
        final long effectiveTargetId = assignedTargetId != null
                ? assignedTargetId
                : resolveDefaultTargetId();
        final boolean locked = realSubmissions.existsFor(testsRepo, testsPath, organizationId);
        final String lockReason = locked
                ? LOCK_REASON_EXISTING_REAL_SUBMISSIONS
                : null;

        return new TargetAssignmentResponse(
                testsRepo,
                testsPath,
                availableTargets,
                assignedTargetId,
                effectiveTargetId,
                locked,
                lockReason);
    }

    /** Mutates target assignment for challenge tuple (HU-10.3-T3).
     * @param rawTestsRepo repository of tests (any capitalization)
     * @param testsPath relative path to tests
     * @param targetId target to assign or null
     * @param actor user performing assignment
     * @return updated target assignment response */
    @Transactional
    public TargetAssignmentResponse assign(
            final String rawTestsRepo,
            final String testsPath,
            final Long targetId,
            final String actor) {
        final String testsRepo = TestsScope.normalizeRepo(rawTestsRepo);
        final UUID organizationId = organizationContext.currentOrganizationId();
        final boolean locked = realSubmissions.existsFor(testsRepo, testsPath, organizationId);
        final Optional<ChallengeTargetAssignment> current = assignments.find(testsRepo, testsPath, organizationId);
        final Long currentTargetId = current.map(ChallengeTargetAssignment::pipelineTargetId).orElse(null);

        if (locked) {
            if (Objects.equals(targetId, currentTargetId)) {
                return get(testsRepo, testsPath);
            }
            throw new AssignmentLockedException("Cannot modify assignment: real submissions exist for this challenge");
        }

        if (targetId != null) {
            final Optional<TargetOption> target = targetOptions.findById(targetId);
            if (target.isEmpty() || !target.get().active()) {
                throw new TargetNotAssignableException("Pipeline target " + targetId + " is inactive or not found");
            }
            assignments.upsert(testsRepo, testsPath, targetId, actor, organizationId);
        } else {
            assignments.delete(testsRepo, testsPath, organizationId);
        }

        LOG.info("challenge_target_assigned testsRepo={} testsPath={} targetId={} actor={}",
                testsRepo, testsPath, targetId, actor);

        return get(testsRepo, testsPath);
    }

    private long resolveDefaultTargetId() {
        return targetOptions.findDefault()
                .map(TargetOption::id)
                .orElseThrow(() -> new NoDefaultPipelineTargetException(
                        "No active default pipeline target is configured"));
    }

    private List<TargetOptionResponse> resolveAvailableTargets(
            final List<TargetOption> activeTargets,
            final Optional<ChallengeTargetAssignment> assignment) {
        final List<TargetOption> merged = new ArrayList<>(activeTargets);
        if (assignment.isPresent()) {
            final long assignedId = assignment.get().pipelineTargetId();
            final boolean alreadyIncluded = merged.stream()
                    .anyMatch(option -> option.id() == assignedId);
            if (!alreadyIncluded) {
                targetOptions.findById(assignedId).ifPresent(merged::add);
                merged.sort(Comparator.comparingLong(TargetOption::id));
            }
        }
        return merged.stream()
                .map(TargetOptionResponse::from)
                .toList();
    }
}
