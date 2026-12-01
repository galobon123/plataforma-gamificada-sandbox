package ar.edu.utn.frc.tup.p4.grading.adapter.persistence;

import ar.edu.utn.frc.tup.p4.grading.domain.port.GradingProfileCatalog;
import ar.edu.utn.frc.tup.p4.grading.domain.profile.ToolSnapshot;
import ar.edu.utn.frc.tup.p4.shared.errors.ApiException;
import ar.edu.utn.frc.tup.p4.shared.errors.ErrorCode;
import org.springframework.http.HttpStatus;

import java.util.Map;

/**
 * Reads the profile once, at job insert, and freezes it (HU-12.3-T2).
 */
final class ToolSnapshotAtAccept {

    private ToolSnapshotAtAccept() {
    }

    /**
     * Freezes the catalog profile of a job being accepted.
     *
     * @param catalog the live catalog
     * @param profileId the profile the job is accepted with
     * @return what the job keeps from that profile
     * @throws ApiException 422 {@code SANDBOX_UNSUPPORTED_LANGUAGE}, the same response an unknown profile gets at
     *     admission, when the profile is gone: a job is never saved without its snapshot
     */
    static ToolSnapshot of(final GradingProfileCatalog catalog, final String profileId) {
        return catalog.find(profileId).map(ToolSnapshot::of).orElseThrow(() -> new ApiException(
                HttpStatus.UNPROCESSABLE_ENTITY, ErrorCode.SANDBOX_UNSUPPORTED_LANGUAGE,
                "The requested profile is not in the catalog.", null, Map.of("profileId", profileId)));
    }
}
