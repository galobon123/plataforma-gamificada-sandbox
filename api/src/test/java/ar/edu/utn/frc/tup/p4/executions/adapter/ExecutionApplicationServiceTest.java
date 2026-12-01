package ar.edu.utn.frc.tup.p4.executions.adapter;

import ar.edu.utn.frc.tup.p4.TestOrganizationIds;
import ar.edu.utn.frc.tup.p4.authz.ActiveOrganizationGuard;
import ar.edu.utn.frc.tup.p4.authz.AuthzIdentity;

import ar.edu.utn.frc.tup.p4.shared.errors.ApiException;
import ar.edu.utn.frc.tup.p4.shared.errors.ErrorCode;
import ar.edu.utn.frc.tup.p4.executions.adapter.controller.CreateExecutionRequest;
import ar.edu.utn.frc.tup.p4.executions.adapter.controller.CreateExecutionRequest.SourceRequest;
import ar.edu.utn.frc.tup.p4.executions.adapter.controller.CreateExecutionRequest.TestsRequest;
import ar.edu.utn.frc.tup.p4.executions.adapter.controller.ExecutionRejectionMapper;
import ar.edu.utn.frc.tup.p4.executions.domain.port.GradingJobRegistry;
import ar.edu.utn.frc.tup.p4.executions.domain.Execution;
import ar.edu.utn.frc.tup.p4.executions.domain.ExecutionAccepted;
import ar.edu.utn.frc.tup.p4.executions.domain.ExecutionIdentity;
import ar.edu.utn.frc.tup.p4.executions.domain.ExecutionSnapshot;
import ar.edu.utn.frc.tup.p4.executions.domain.ExecutionStatus;
import ar.edu.utn.frc.tup.p4.executions.domain.GradingInputs;
import ar.edu.utn.frc.tup.p4.executions.domain.PublicationIdentity;
import ar.edu.utn.frc.tup.p4.executions.domain.RepoRef;
import ar.edu.utn.frc.tup.p4.executions.domain.port.ExecutionRepository;
import ar.edu.utn.frc.tup.p4.authz.OrganizationContext;
import ar.edu.utn.frc.tup.p4.authz.ResourceNotFoundException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * Unit tests for source-path acceptance in {@link ExecutionApplicationService}
 * (HU-1.1-T3, T4; revisión del PR #213).
 */
@ExtendWith(MockitoExtension.class)
@SuppressWarnings("PMD.AvoidDuplicateLiterals")
class ExecutionApplicationServiceTest {

    private static final String SHA = "3f9a1c2e4b5d6f708192a3b4c5d6e7f809102132";

    /** Valid UUID for the pair-lookup result: the port returns {@link UUID}, not a raw string. */
    private static final String EXISTING_ID = "11111111-1111-1111-1111-111111111111";

    @Mock
    private ExecutionRepository executionRepository;

    @Mock
    private GradingJobRegistry gradingJobRegistry;

    @Mock
    private SourceAdmissionGuard sourceAdmissionGuard;

    @Mock
    private OrganizationContext organizationContext;

    @Mock
    private ActiveOrganizationGuard activeOrganizationGuard;

    private ExecutionRejectionMapper rejectionMapper;

    private ExecutionApplicationService applicationService;

    @BeforeEach
    void setUp() {
        this.rejectionMapper = new ExecutionRejectionMapper();
        when(organizationContext.currentOrganizationId()).thenReturn(TestOrganizationIds.ORGANIZATION_ID);
        when(organizationContext.currentIdentity()).thenReturn(mock(AuthzIdentity.class));
        this.applicationService = new ExecutionApplicationService(
                executionRepository, gradingJobRegistry, sourceAdmissionGuard, rejectionMapper, organizationContext,
                stackId -> true, activeOrganizationGuard);
    }

    private CreateExecutionRequest sourceRequest(final String studentId) {
        return new CreateExecutionRequest(
                "java21-junit",
                studentId,
                "course-1",
                "att-1",
                new SourceRequest("tpi-org/student-1", SHA),
                new TestsRequest("tpi-org/private-tests", SHA, "challenges/ej1"),
                null);
    }

    @Test
    void anInactiveOrganizationIsRefusedForNewWorkBeforeAnythingIsStored() {
        when(executionRepository.findByIdempotencyKey("key-inactive", TestOrganizationIds.ORGANIZATION_ID))
                .thenReturn(Optional.empty());
        when(gradingJobRegistry.findExecutionIdByAttemptIdAndSourceSha("att-1", SHA,
                TestOrganizationIds.ORGANIZATION_ID)).thenReturn(Optional.empty());
        doThrow(new ResourceNotFoundException()).when(activeOrganizationGuard)
                .requireActive(TestOrganizationIds.ORGANIZATION_ID);

        assertThrows(ResourceNotFoundException.class,
                () -> applicationService.acceptSource(sourceRequest("student-1"), "key-inactive"));

        verify(executionRepository, never()).saveIfAbsent(any());
        verify(gradingJobRegistry, never()).insertPendingJob(any(), any(), any(), any(), any(UUID.class));
        verifyNoInteractions(sourceAdmissionGuard);
    }

    @Test
    void anIdempotentReplayDoesNotConsultTheOrganizationState() {
        final CreateExecutionRequest request = sourceRequest("student-1");
        final Execution existing = reconstitute("existing-replay-id", "student-1", "course-1",
                computeFingerprint(request), ExecutionStatus.RUNNING);
        when(executionRepository.findByIdempotencyKey("key-replay", TestOrganizationIds.ORGANIZATION_ID))
                .thenReturn(Optional.of(existing));

        final ExecutionAccepted accepted = applicationService.acceptSource(request, "key-replay");

        assertEquals("existing-replay-id", accepted.executionId());
        verifyNoInteractions(activeOrganizationGuard);
    }

    @Test
    void acceptSource_handsThePublicationIdentityToTheNewJob() {
        final String id = "3b1f6c2e-9d4a-3e5b-8c7d-1a2b3c4d5e6f";
        final String revision = "0123456789abcdef".repeat(4);
        final CreateExecutionRequest request = new CreateExecutionRequest("java21-junit", "student-1", "course-1",
                "att-1", new SourceRequest("tpi-org/student-1", SHA),
                new TestsRequest("tpi-org/private-tests", SHA, "challenges/ej1"), null, id, revision, null);
        when(executionRepository.findByIdempotencyKey("key-pub", TestOrganizationIds.ORGANIZATION_ID)).thenReturn(Optional.empty());
        when(gradingJobRegistry.findExecutionIdByAttemptIdAndSourceSha("att-1", SHA, TestOrganizationIds.ORGANIZATION_ID)).thenReturn(Optional.empty());
        when(executionRepository.saveIfAbsent(any(Execution.class))).thenReturn(true);

        final ExecutionAccepted accepted = applicationService.acceptSource(request, "key-pub");

        verify(gradingJobRegistry).insertPendingJob(eq(UUID.fromString(accepted.executionId())), eq("att-1"),
                eq("java21-junit"), any(GradingInputs.class), eq(null),
                eq(new PublicationIdentity(id, revision)), eq(TestOrganizationIds.ORGANIZATION_ID));
        verify(gradingJobRegistry, never()).insertPendingJob(any(), any(), any(), any(), any(UUID.class));
    }

    @Test
    void acceptSource_orchestratesSavingQueuedExecutionAndPendingGradingJob_andReturnsAccepted() {
        final String idempotencyKey = "key-abc";
        final CreateExecutionRequest request = sourceRequest("student-1");

        when(executionRepository.findByIdempotencyKey(idempotencyKey, TestOrganizationIds.ORGANIZATION_ID))
                .thenReturn(Optional.empty());
        when(gradingJobRegistry.findExecutionIdByAttemptIdAndSourceSha(
                request.attemptId(), request.source().sha(), TestOrganizationIds.ORGANIZATION_ID))
                .thenReturn(Optional.empty());
        when(executionRepository.saveIfAbsent(any(Execution.class))).thenReturn(true);

        final ExecutionAccepted accepted = applicationService.acceptSource(request, idempotencyKey);

        assertNotNull(accepted);
        assertNotNull(accepted.executionId());
        assertEquals(ExecutionStatus.QUEUED, accepted.status());

        final ArgumentCaptor<Execution> executionCaptor = ArgumentCaptor.forClass(Execution.class);
        verify(executionRepository).saveIfAbsent(executionCaptor.capture());
        final Execution saved = executionCaptor.getValue();
        assertEquals(accepted.executionId(), saved.getId());
        assertEquals("java21-junit", saved.getProfileId());
        assertEquals("student-1", saved.getStudentId());
        assertEquals("course-1", saved.getCourseId());
        assertEquals(idempotencyKey, saved.getIdempotencyKey());
        assertEquals(ExecutionStatus.QUEUED, saved.getStatus());

// Issue #214 (pt. 3): replay-by-key, then pair lock + pair replay, then admission only for new pairs
        final InOrder inOrder = inOrder(executionRepository, sourceAdmissionGuard, gradingJobRegistry);
        inOrder.verify(executionRepository).findByIdempotencyKey(
                idempotencyKey, TestOrganizationIds.ORGANIZATION_ID);
        inOrder.verify(gradingJobRegistry).acquireSourcePairLock(
                "att-1", SHA, TestOrganizationIds.ORGANIZATION_ID);
        inOrder.verify(gradingJobRegistry).findExecutionIdByAttemptIdAndSourceSha(
                "att-1", SHA, TestOrganizationIds.ORGANIZATION_ID);
        inOrder.verify(sourceAdmissionGuard).verify(
                "java21-junit", "student-1", "att-1", SHA, TestOrganizationIds.ORGANIZATION_ID);

        verify(gradingJobRegistry).insertPendingJob(
                eq(UUID.fromString(saved.getId())),
                eq("att-1"),
                eq("java21-junit"),
                eq(new GradingInputs(
                        new RepoRef("tpi-org/student-1", SHA),
                        new RepoRef("tpi-org/private-tests", SHA),
                        "challenges/ej1")),
                eq(TestOrganizationIds.ORGANIZATION_ID));
    }

    @Test
    void acceptSource_whenPairReplayForSameStudent_returnsRealStatusNotAlwaysQueued() {
        final CreateExecutionRequest request = sourceRequest("student-1");
        final Execution completed = reconstitute(EXISTING_ID, "student-1", "course-1",
                computeFingerprint(request), ExecutionStatus.COMPLETED);

        when(executionRepository.findByIdempotencyKey(
                "key-another", TestOrganizationIds.ORGANIZATION_ID)).thenReturn(Optional.empty());
        when(gradingJobRegistry.findExecutionIdByAttemptIdAndSourceSha(
                "att-1", SHA, TestOrganizationIds.ORGANIZATION_ID))
                .thenReturn(Optional.of(UUID.fromString(EXISTING_ID)));
        when(executionRepository.findById(EXISTING_ID)).thenReturn(Optional.of(completed));

        final ExecutionAccepted accepted = applicationService.acceptSource(request, "key-another");

        assertEquals(EXISTING_ID, accepted.executionId());
        assertEquals(ExecutionStatus.COMPLETED, accepted.status());
        verify(executionRepository, never()).saveIfAbsent(any());
        verify(gradingJobRegistry, never()).insertPendingJob(any(), any(), any(), any(), any(UUID.class));
    }

    @Test
    void acceptSource_whenPairOwnedByAnotherStudent_throwsConflict() {
        final CreateExecutionRequest request = sourceRequest("student-1");
        // The stored execution belongs to another student: no cross-student leak through attempt_id + sha.
        final Execution otherStudent = reconstitute(EXISTING_ID, "student-other", "course-1",
                "some-other-fingerprint", ExecutionStatus.QUEUED);

        when(executionRepository.findByIdempotencyKey(
                "key-leak", TestOrganizationIds.ORGANIZATION_ID)).thenReturn(Optional.empty());
        when(gradingJobRegistry.findExecutionIdByAttemptIdAndSourceSha(
                "att-1", SHA, TestOrganizationIds.ORGANIZATION_ID))
                .thenReturn(Optional.of(UUID.fromString(EXISTING_ID)));
        when(executionRepository.findById(EXISTING_ID)).thenReturn(Optional.of(otherStudent));

        final ApiException exception = assertThrows(ApiException.class,
                () -> applicationService.acceptSource(request, "key-leak"));

        assertEquals(HttpStatus.CONFLICT, exception.getStatus());
        assertEquals(ErrorCode.SANDBOX_IDEMPOTENCY_CONFLICT, exception.getCode());
        verify(executionRepository, never()).saveIfAbsent(any());
        verify(gradingJobRegistry, never()).insertPendingJob(any(), any(), any(), any(), any(UUID.class));
    }

    @Test
    void acceptSource_whenPairReplayHasDifferentPayload_throwsConflict() {
        final CreateExecutionRequest request = sourceRequest("student-1");
        // Same student, same pair, but a different payload fingerprint (e.g. different tests.path).
        final Execution differentPayload = reconstitute(EXISTING_ID, "student-1", "course-1",
                "different-fingerprint", ExecutionStatus.QUEUED);

        when(executionRepository.findByIdempotencyKey(
                "key-diff-pair", TestOrganizationIds.ORGANIZATION_ID)).thenReturn(Optional.empty());
        when(gradingJobRegistry.findExecutionIdByAttemptIdAndSourceSha(
                "att-1", SHA, TestOrganizationIds.ORGANIZATION_ID))
                .thenReturn(Optional.of(UUID.fromString(EXISTING_ID)));
        when(executionRepository.findById(EXISTING_ID)).thenReturn(Optional.of(differentPayload));

        final ApiException exception = assertThrows(ApiException.class,
                () -> applicationService.acceptSource(request, "key-diff-pair"));

        assertEquals(HttpStatus.CONFLICT, exception.getStatus());
        assertEquals(ErrorCode.SANDBOX_IDEMPOTENCY_CONFLICT, exception.getCode());
    }

    @Test
    void acceptSource_whenIdempotencyKeyAlreadyUsedWithSamePayload_returnsExistingExecutionAndSkipsAdmission() {
        final String idempotencyKey = "key-same";
        final CreateExecutionRequest request = sourceRequest("student-1");
        final Execution existing = reconstitute("existing-key-id", "student-1", "course-1",
                computeFingerprint(request), ExecutionStatus.RUNNING);

        when(executionRepository.findByIdempotencyKey(
                idempotencyKey, TestOrganizationIds.ORGANIZATION_ID)).thenReturn(Optional.of(existing));

        final ExecutionAccepted accepted = applicationService.acceptSource(request, idempotencyKey);

        assertEquals("existing-key-id", accepted.executionId());
        assertEquals(ExecutionStatus.RUNNING, accepted.status());

        // PR #213: a legitimate retry resolves before limits and never touches the pair lock
        verify(sourceAdmissionGuard, never()).verify(any(), any(), any(), any(), any());
        verify(gradingJobRegistry, never()).acquireSourcePairLock(any(), any(), any());
        verify(executionRepository, never()).saveIfAbsent(any());
        verify(gradingJobRegistry, never()).insertPendingJob(any(), any(), any(), any(), any(UUID.class));
    }

    private CreateExecutionRequest publishedRequest(final String revision) {
        return new CreateExecutionRequest("java21-junit", "student-1", "course-1", "att-1",
                new SourceRequest("tpi-org/student-1", SHA),
                new TestsRequest("tpi-org/private-tests", SHA, "challenges/ej1"), null,
                "3b1f6c2e-9d4a-3e5b-8c7d-1a2b3c4d5e6f", revision, null);
    }

    // The publication identity is part of the payload fingerprint: the same key with the same publication replays,
    // with another revision it is a different payload and a 409, never a silent replay of the old job.
    @Test
    void acceptSource_replayingAKeyWithAnotherPublicationRevisionIsAConflict() {
        final String revision = "0123456789abcdef".repeat(4);
        when(executionRepository.findByIdempotencyKey("key-pub-1", TestOrganizationIds.ORGANIZATION_ID))
                .thenReturn(Optional.empty());
        when(gradingJobRegistry.findExecutionIdByAttemptIdAndSourceSha("att-1", SHA,
                TestOrganizationIds.ORGANIZATION_ID)).thenReturn(Optional.empty());
        when(executionRepository.saveIfAbsent(any(Execution.class))).thenReturn(true);
        applicationService.acceptSource(publishedRequest(revision), "key-pub-1");
        final ArgumentCaptor<Execution> saved = ArgumentCaptor.forClass(Execution.class);
        verify(executionRepository).saveIfAbsent(saved.capture());
        final Execution existing = reconstitute("existing-pub-id", "student-1", "course-1",
                saved.getValue().getBundleFingerprint(), ExecutionStatus.QUEUED);
        when(executionRepository.findByIdempotencyKey("key-pub-2", TestOrganizationIds.ORGANIZATION_ID))
                .thenReturn(Optional.of(existing));

        assertEquals("existing-pub-id",
                applicationService.acceptSource(publishedRequest(revision), "key-pub-2").executionId());
        final ApiException exception = assertThrows(ApiException.class,
                () -> applicationService.acceptSource(publishedRequest("f".repeat(64)), "key-pub-2"));
        assertEquals(ErrorCode.SANDBOX_IDEMPOTENCY_CONFLICT, exception.getCode());
    }

    @Test
    void acceptSource_whenIdempotencyKeyAlreadyUsedWithDifferentPayload_throwsConflictException() {
        final String idempotencyKey = "key-conflict";
        final CreateExecutionRequest request = sourceRequest("student-1");
        final Execution existing = reconstitute("existing-key-id", "student-1", "course-1",
                "different-fingerprint", ExecutionStatus.QUEUED);

        when(executionRepository.findByIdempotencyKey(
                idempotencyKey, TestOrganizationIds.ORGANIZATION_ID)).thenReturn(Optional.of(existing));

        final ApiException exception = assertThrows(ApiException.class,
                () -> applicationService.acceptSource(request, idempotencyKey));

        assertEquals(HttpStatus.CONFLICT, exception.getStatus());
        assertEquals(ErrorCode.SANDBOX_IDEMPOTENCY_CONFLICT, exception.getCode());
        verify(executionRepository, never()).saveIfAbsent(any());
        verify(gradingJobRegistry, never()).insertPendingJob(any(), any(), any(), any(), any(UUID.class));
    }

    @Test
    void acceptSource_whenAdmissionRejects_propagatesAfterPairReplayWithoutPersisting() {
        final CreateExecutionRequest request = sourceRequest("student-1");
        final ApiException rejected = new ApiException(HttpStatus.TOO_MANY_REQUESTS,
                ErrorCode.SANDBOX_STUDENT_LIMIT_EXCEEDED, "student concurrency limit reached");

        when(executionRepository.findByIdempotencyKey(
                "key-limited", TestOrganizationIds.ORGANIZATION_ID)).thenReturn(Optional.empty());
        doThrow(rejected).when(sourceAdmissionGuard).verify(
                "java21-junit", "student-1", "att-1", SHA, TestOrganizationIds.ORGANIZATION_ID);

        final ApiException exception = assertThrows(ApiException.class,
                () -> applicationService.acceptSource(request, "key-limited"));

        assertEquals(ErrorCode.SANDBOX_STUDENT_LIMIT_EXCEEDED, exception.getCode());
// Issue #214 (pt. 3): the pair lock is taken (and released by the rollback) before admission;
        // limits only gate new pairs, so the lock is held even when admission rejects.
        verify(gradingJobRegistry).acquireSourcePairLock("att-1", SHA, TestOrganizationIds.ORGANIZATION_ID);
        verify(executionRepository, never()).saveIfAbsent(any());
        verify(gradingJobRegistry, never()).insertPendingJob(any(), any(), any(), any(), any(UUID.class));
    }

    private Execution reconstitute(final String id, final String studentId, final String courseId,
                                   final String fingerprint, final ExecutionStatus status) {
        final ExecutionIdentity identity = new ExecutionIdentity(
                "idem",
                "java21-junit",
                studentId,
                courseId,
                TestOrganizationIds.ORGANIZATION_ID,
                null,
                null
        );
        return Execution.reconstitute(new ExecutionSnapshot(id, identity, fingerprint, status));
    }

    private String computeFingerprint(final CreateExecutionRequest request) {
        final StringBuilder raw = new StringBuilder();
        appendField(raw, request.profileId());
        appendField(raw, request.studentId());
        appendField(raw, request.courseId());
        appendField(raw, request.attemptId());
        appendField(raw, request.source().repo());
        appendField(raw, request.source().sha());
        appendField(raw, request.tests().repo());
        appendField(raw, request.tests().sha());
        appendField(raw, request.tests().path());
        try {
            final MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest(raw.toString().getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }

    private static void appendField(final StringBuilder out, final String value) {
        final String safe = value == null ? "" : value;
        out.append(safe.length()).append(':').append(safe);
    }
}
