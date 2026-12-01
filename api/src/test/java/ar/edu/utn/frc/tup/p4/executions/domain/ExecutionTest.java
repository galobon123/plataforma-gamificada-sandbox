package ar.edu.utn.frc.tup.p4.executions.domain;

import ar.edu.utn.frc.tup.p4.TestOrganizationIds;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

class ExecutionTest {

    @Test
    void createsForSourceInQueuedStatusWithAGeneratedId() {
        Execution execution = Execution.createForSource(
                "submission-1:1",
                "java21-junit",
                "student-1",
                "course-1",
                TestOrganizationIds.ORGANIZATION_ID,
                "fingerprint-1"
        );

        assertNotNull(execution.getId());
        assertEquals(ExecutionStatus.QUEUED, execution.getStatus());
        assertEquals("submission-1:1", execution.getIdempotencyKey());
        assertEquals("java21-junit", execution.getProfileId());
        assertEquals("student-1", execution.getStudentId());
        assertEquals("course-1", execution.getCourseId());
        assertEquals("fingerprint-1", execution.getBundleFingerprint());
    }

    @Test
    void reconstitutesAnExecutionFromAPersistedSnapshot() {
        ExecutionIdentity identity = new ExecutionIdentity(
                "submission-2:1",
                "java21-junit",
                "student-2",
                "course-2",
                TestOrganizationIds.ORGANIZATION_ID,
                null,
                null
        );
        ExecutionSnapshot snapshot = new ExecutionSnapshot("existing-id", identity, "fingerprint-2",
                ExecutionStatus.COMPLETED);

        Execution execution = Execution.reconstitute(snapshot);

        assertEquals("existing-id", execution.getId());
        assertEquals(ExecutionStatus.COMPLETED, execution.getStatus());
        assertEquals("submission-2:1", execution.getIdempotencyKey());
        assertEquals("java21-junit", execution.getProfileId());
        assertEquals("student-2", execution.getStudentId());
        assertEquals("course-2", execution.getCourseId());
        assertEquals("fingerprint-2", execution.getBundleFingerprint());
    }
}
