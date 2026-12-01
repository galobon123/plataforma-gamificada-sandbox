package ar.edu.utn.frc.tup.p4.grading.domain.port;

import ar.edu.utn.frc.tup.p4.grading.domain.profile.ProfileAuditEntry;

/**
 * Output port for persisting grading profile audit trails (#403).
 */
public interface ProfileAuditWriter {

    /**
     * Records a profile mutation audit entry.
     *
     * @param entry the audit entry to persist
     */
    void record(ProfileAuditEntry entry);
}
