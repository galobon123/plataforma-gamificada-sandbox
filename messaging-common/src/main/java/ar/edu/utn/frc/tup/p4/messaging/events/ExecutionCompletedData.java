package ar.edu.utn.frc.tup.p4.messaging.events;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.math.BigDecimal;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * Payload (data) of the {@code ExecutionCompleted} event (HU-10 / T-10-01).
 * Carries the status and the correlation metadata that consumers need,
 * leaving out the raw output and the heavy tool reports (CA1, CA2).
 *
 * <p>{@code attemptId}, {@code sha} and {@code score} belong to the new path (repo + sha, HU-7.1-T2) and are
 * additive: on the current path ({@code files[]}) they are null and {@code NON_NULL} omits them, so the event
 * is identical to the old one. The per-suite and per-test detail does not travel here; it goes through the {@code GET}.
 *
 * @param executionId    unique run id (canonical UUID, Kafka key)
 * @param idempotencyKey idempotency key of the original submission
 * @param studentId      id of the student that owns the submission
 * @param courseId       id of the related course
 * @param status         terminal status of the run
 * @param profileId      execution profile used (optional)
 * @param finishedAt     UTC end time in ISO-8601 / RFC 3339 format (optional)
 * @param attemptId      G05 attempt the grading belongs to (optional, goes together with sha)
 * @param sha            graded commit of the student code, not the tests one (optional, goes with attemptId)
 * @param score          test score; absent when there was none, for example after an
 *                       infrastructure failure (optional, new path only)
 * @param runnerImageDigest runner image used, pinned by SHA-256 digest (optional, issue #396)
 * @param executorKind   kind of executor that processed the run (optional, issue #396)
 * @param failureCause   technical cause of failure when status is INTERNAL_ERROR (optional, HU-12.1-T2)
 * @param runNumber      run that closed: 0 the original, N the N-th re-run; consumers deduplicate by
 *                       {@code executionId + runNumber} (optional, HU-12.2-T3, D57)
 * @param outcome        GRADED, NOT_APPLICABLE or ERROR; absent when the run has no score and did not fail
 *                       (optional, HU-12.2-T3, D51)
 * @param toolVersion    version of the tool image the run used, frozen when the evaluation was accepted;
 *                       absent for runs accepted before it was recorded (optional, HU-12.3-T2, D66)
 * @param organizationId owning organization UUID (optional for legacy payloads)
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
@SuppressWarnings("PMD.CommentSize")
public record ExecutionCompletedData(
        String executionId,
        String idempotencyKey,
        String studentId,
        String courseId,
        String status,
        String profileId,
        String finishedAt,
        String attemptId,
        String sha,
        Score score,
        String runnerImageDigest,
        String executorKind,
        String failureCause,
        Integer runNumber,
        String outcome,
        String toolVersion,
        String organizationId) {

    /** Closed set of terminal statuses valid for this event. */
    public static final Set<String> TERMINAL_STATUSES = Set.of(
            "COMPLETED",
            "TIMEOUT",
            "MEMORY_LIMIT",
            "INTERNAL_ERROR");

    /** Closed set of outcomes (D51). */
    public static final Set<String> OUTCOMES = Set.of("GRADED", "NOT_APPLICABLE", "ERROR");

    /** SHA-1 of a git commit: 40 lowercase hexadecimal characters (HU-1.1, repo + sha contract). */
    private static final Pattern COMMIT_SHA = Pattern.compile("[0-9a-f]{40}");

    /** Format of a runner image pinned by sha256 with 64 lowercase hexadecimal characters (issue #396). */
    private static final Pattern RUNNER_IMAGE_DIGEST = Pattern.compile(".+@sha256:[0-9a-f]{64}");

    /** Closed set of valid executor kinds (ExecutorKind, issue #396). */
    public static final Set<String> VALID_EXECUTOR_KINDS = Set.of(
            "GITHUB_ACTIONS",
            "JENKINS",
            "LOCAL_DOCKER");

    /**
     * Compact constructor that validates the business invariants.
     *
     * @param executionId       unique run id
     * @param idempotencyKey    idempotency key
     * @param studentId         student id
     * @param courseId          course id
     * @param status            terminal status
     * @param profileId         execution profile
     * @param finishedAt        UTC end time
     * @param attemptId         G05 attempt
     * @param sha               graded commit of the student code
     * @param score             test score
     * @param runnerImageDigest runner image with digest
     * @param executorKind      executor kind
     * @param failureCause      technical failure cause
     * @param runNumber         run that closed
     * @param outcome           outcome of the run
     * @param toolVersion       version of the tool image the run used
     * @param organizationId    owning organization
     */
    public ExecutionCompletedData {
        if (executionId == null || !isCanonicalUuid(executionId)) {
            throw new IllegalArgumentException("executionId debe ser un UUID canónico no nulo");
        }
        if (idempotencyKey == null || idempotencyKey.isBlank()) {
            throw new IllegalArgumentException("idempotencyKey no puede ser nula ni estar en blanco");
        }
        if (studentId == null || studentId.isBlank()) {
            throw new IllegalArgumentException("studentId no puede ser nulo ni estar en blanco");
        }
        if (courseId == null || courseId.isBlank()) {
            throw new IllegalArgumentException("courseId no puede ser nulo ni estar en blanco");
        }
        if (status == null || !TERMINAL_STATUSES.contains(status)) {
            throw new IllegalArgumentException("status debe ser un estado terminal válido: " + TERMINAL_STATUSES);
        }
        if (finishedAt != null && !UtcTimestamps.isValidUtcInstant(finishedAt)) {
            throw new IllegalArgumentException("finishedAt debe ser una marca temporal UTC válida terminada en 'Z'");
        }
        validateGradingFields(attemptId, sha, score);
        if (runnerImageDigest != null && !RUNNER_IMAGE_DIGEST.matcher(runnerImageDigest).matches()) {
            throw new IllegalArgumentException(
                    "runnerImageDigest debe estar fijada por sha256 con 64 caracteres hexadecimales");
        }
        if (executorKind != null && (!VALID_EXECUTOR_KINDS.contains(executorKind) || executorKind.isBlank())) {
            throw new IllegalArgumentException(
                    "executorKind debe ser uno de " + VALID_EXECUTOR_KINDS);
        }
        if (failureCause != null && !"INTERNAL_ERROR".equals(status)) {
            throw new IllegalArgumentException("failureCause solo puede venir cuando status es INTERNAL_ERROR");
        }
        if (runNumber != null && runNumber < 0) {
            throw new IllegalArgumentException("runNumber no puede ser negativo");
        }
        validateOutcome(status, score, outcome);
        if (toolVersion != null && toolVersion.isBlank()) {
            throw new IllegalArgumentException("toolVersion no puede estar en blanco");
        }
        if (organizationId != null && !isCanonicalUuid(organizationId)) {
            throw new IllegalArgumentException("organizationId debe ser un UUID canónico");
        }
    }

    /**
     * Constructor without the organization for payloads created before organization scope was added.
     *
     * @param execId            unique run id
     * @param idempKey          idempotency key
     * @param student           student id
     * @param course            course id
     * @param terminalStatus    terminal status
     * @param profile           execution profile
     * @param finished          UTC end time
     * @param attempt           G05 attempt
     * @param commitSha         graded commit of the student code
     * @param testScore         test score
     * @param runnerImgDigest   runner image with digest
     * @param execKind          executor kind
     * @param cause             technical failure cause
     * @param run               run that closed
     * @param runOutcome        outcome of the run
     * @param tool              version of the tool image the run used
     */
    public ExecutionCompletedData(
            final String execId,
            final String idempKey,
            final String student,
            final String course,
            final String terminalStatus,
            final String profile,
            final String finished,
            final String attempt,
            final String commitSha,
            final Score testScore,
            final String runnerImgDigest,
            final String execKind,
            final String cause,
            final Integer run,
            final String runOutcome,
            final String tool) {
        this(execId, idempKey, student, course, terminalStatus, profile, finished,
                attempt, commitSha, testScore, runnerImgDigest, execKind, cause, run, runOutcome, tool, null);
    }

    /**
     * Constructor without the HU-12.2-T3 fields for backward compatibility.
     *
     * @param execId            unique run id
     * @param idempKey          idempotency key
     * @param student           student id
     * @param course            course id
     * @param terminalStatus    terminal status
     * @param profile           execution profile
     * @param finished          UTC end time
     * @param attempt           G05 attempt
     * @param commitSha         graded commit of the student code
     * @param testScore         test score
     * @param runnerImgDigest   runner image with digest
     * @param execKind          executor kind
     * @param cause             technical failure cause
     */
    public ExecutionCompletedData(
            final String execId,
            final String idempKey,
            final String student,
            final String course,
            final String terminalStatus,
            final String profile,
            final String finished,
            final String attempt,
            final String commitSha,
            final Score testScore,
            final String runnerImgDigest,
            final String execKind,
            final String cause) {
        this(execId, idempKey, student, course, terminalStatus, profile, finished,
                attempt, commitSha, testScore, runnerImgDigest, execKind, cause, null, null, null);
    }

    /**
     * Constructor without toolVersion for backward compatibility.
     *
     * @param execId            unique run id
     * @param idempKey          idempotency key
     * @param student           student id
     * @param course            course id
     * @param terminalStatus    terminal status
     * @param profile           execution profile
     * @param finished          UTC end time
     * @param attempt           G05 attempt
     * @param commitSha         graded commit of the student code
     * @param testScore         test score
     * @param runnerImgDigest   runner image with digest
     * @param execKind          executor kind
     * @param cause             technical failure cause
     * @param runNo             regrade run number
     * @param evaluationOutcome outcome
     */
    public ExecutionCompletedData(
            final String execId,
            final String idempKey,
            final String student,
            final String course,
            final String terminalStatus,
            final String profile,
            final String finished,
            final String attempt,
            final String commitSha,
            final Score testScore,
            final String runnerImgDigest,
            final String execKind,
            final String cause,
            final Integer runNo,
            final String evaluationOutcome) {
        this(execId, idempKey, student, course, terminalStatus, profile, finished,
                attempt, commitSha, testScore, runnerImgDigest, execKind, cause, runNo, evaluationOutcome, null);
    }

    /**
     * Constructor without failureCause for backward compatibility.
     *
     * @param execId            unique run id
     * @param idempKey          idempotency key
     * @param student           student id
     * @param course            course id
     * @param terminalStatus    terminal status
     * @param profile           execution profile
     * @param finished          UTC end time
     * @param attempt           G05 attempt
     * @param commitSha         graded commit of the student code
     * @param testScore         test score
     * @param runnerImgDigest   runner image with digest
     * @param execKind          executor kind
     */
    public ExecutionCompletedData(
            final String execId,
            final String idempKey,
            final String student,
            final String course,
            final String terminalStatus,
            final String profile,
            final String finished,
            final String attempt,
            final String commitSha,
            final Score testScore,
            final String runnerImgDigest,
            final String execKind) {
        this(execId, idempKey, student, course, terminalStatus, profile, finished,
                attempt, commitSha, testScore, runnerImgDigest, execKind, null);
    }

    /**
     * Constructor with the repo + sha path fields (HU-7.1-T2) and no executor fields (compatibility).
     *
     * @param executionId    unique run id
     * @param idempotencyKey idempotency key
     * @param studentId      student id
     * @param courseId       course id
     * @param status         terminal status
     * @param profileId      execution profile
     * @param finishedAt     UTC end time
     * @param attemptId      G05 attempt
     * @param sha            graded commit of the student code
     * @param score          test score
     */
    public ExecutionCompletedData(
            final String execId,
            final String idempKey,
            final String student,
            final String course,
            final String terminalStatus,
            final String profile,
            final String finished,
            final String attempt,
            final String commitSha,
            final Score testScore) {
        this(execId, idempKey, student, course, terminalStatus, profile, finished,
                attempt, commitSha, testScore, null, null);
    }

    /**
     * Constructor of the current path ({@code files[]}): without the HU-7.1-T2 fields.
     *
     * @param execId         unique id
     * @param idempKey       idempotency key
     * @param student        student id
     * @param course         course id
     * @param terminalStatus terminal status
     * @param profile        execution profile
     * @param finished       UTC end time
     */
    public ExecutionCompletedData(
            final String execId,
            final String idempKey,
            final String student,
            final String course,
            final String terminalStatus,
            final String profile,
            final String finished) {
        this(execId, idempKey, student, course, terminalStatus, profile, finished, null, null, null);
    }

    /**
     * Convenience constructor without optional metadata.
     *
     * @param execId         unique id
     * @param idempKey       idempotency key
     * @param student        student id
     * @param course         course id
     * @param terminalStatus terminal status
     */
    public ExecutionCompletedData(
            final String execId,
            final String idempKey,
            final String student,
            final String course,
            final String terminalStatus) {
        this(execId, idempKey, student, course, terminalStatus, null, null);
    }

    /**
     * Validates the new path fields. {@code attemptId} and {@code sha} go together because one without the other
     * does not identify the submission; {@code score} exists only when both are present.
     *
     * @param attemptId G05 attempt
     * @param sha       graded commit
     * @param score     test score
     */
    private static void validateGradingFields(final String attemptId, final String sha, final Score score) {
        if (attemptId != null && attemptId.isBlank()) {
            throw new IllegalArgumentException("attemptId no puede estar en blanco");
        }
        if (sha != null && !COMMIT_SHA.matcher(sha).matches()) {
            throw new IllegalArgumentException("sha debe tener 40 caracteres hexadecimales en minúscula");
        }
        if ((attemptId == null) != (sha == null)) {
            throw new IllegalArgumentException("attemptId y sha van juntos: o vienen los dos o ninguno");
        }
        if (score != null && attemptId == null) {
            throw new IllegalArgumentException("score solo puede venir junto con attemptId y sha");
        }
    }

    /**
     * Validates the outcome against the status (D51): {@code ERROR} goes with {@code INTERNAL_ERROR} and only
     * with it, and {@code GRADED} needs a score.
     *
     * @param status  terminal status
     * @param score   test score
     * @param outcome outcome of the run
     */
    private static void validateOutcome(final String status, final Score score, final String outcome) {
        if (outcome == null) {
            return;
        }
        if (!OUTCOMES.contains(outcome)) {
            throw new IllegalArgumentException("outcome debe ser uno de " + OUTCOMES);
        }
        if ("ERROR".equals(outcome) != "INTERNAL_ERROR".equals(status)) {
            throw new IllegalArgumentException("outcome ERROR va con status INTERNAL_ERROR y solo con él");
        }
        if ("GRADED".equals(outcome) && score == null) {
            throw new IllegalArgumentException("outcome GRADED necesita score");
        }
    }

    /**
     * Checks whether a string matches the canonical representation of a UUID v4.
     *
     * @param candidate string to check
     * @return {@code true} if it is a UUID in lowercase canonical format
     */
    private static boolean isCanonicalUuid(final String candidate) {
        try {
            final UUID uuid = UUID.fromString(candidate);
            return uuid.toString().equals(candidate);
        } catch (IllegalArgumentException ex) {
            return false;
        }
    }

    /**
     * Test score of the Sandbox. It is the tests grade, not necessarily the final one: G05 may
     * combine it with other criteria. {@code BigDecimal} so that 87.5 travels as exactly 87.5 and not as
     * a binary approximation.
     *
     * @param earned points obtained, between 0 and {@code max}, with up to 2 decimals
     * @param max    points possible, greater than 0, with up to 2 decimals
     */
    public record Score(BigDecimal earned, BigDecimal max) {

        /** The grade is rounded to 2 decimals before it is published (HU-4.2). */
        private static final int MAX_DECIMALS = 2;

        /**
         * Validates the range and precision of the score.
         *
         * @param earned points obtained
         * @param max    points possible
         */
        public Score {
            if (earned == null) {
                throw new IllegalArgumentException("earned no puede ser nulo");
            }
            if (max == null) {
                throw new IllegalArgumentException("max no puede ser nulo");
            }
            if (earned.signum() < 0) {
                throw new IllegalArgumentException("earned no puede ser negativo");
            }
            if (max.signum() <= 0) {
                throw new IllegalArgumentException("max debe ser mayor que 0");
            }
            if (earned.compareTo(max) > 0) {
                throw new IllegalArgumentException("earned no puede superar max");
            }
            if (decimals(earned) > MAX_DECIMALS || decimals(max) > MAX_DECIMALS) {
                throw new IllegalArgumentException("earned y max admiten hasta 2 decimales");
            }
        }

        /**
         * Counts the significant decimals: 87.500 has 1, not 3.
         *
         * @param value number to evaluate
         * @return number of decimals without trailing zeros
         */
        private static int decimals(final BigDecimal value) {
            return Math.max(0, value.stripTrailingZeros().scale());
        }
    }
}
