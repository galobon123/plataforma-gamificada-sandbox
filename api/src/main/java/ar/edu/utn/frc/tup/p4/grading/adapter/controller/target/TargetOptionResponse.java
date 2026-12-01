package ar.edu.utn.frc.tup.p4.grading.adapter.controller.target;

import ar.edu.utn.frc.tup.p4.grading.domain.TargetOption;
import com.fasterxml.jackson.annotation.JsonProperty;

/**
 * Wire DTO for a selectable pipeline target option (HU-10.3-T2).
 * @param id target identifier
 * @param name display name of the target
 * @param kind target kind
 * @param isDefault whether this target is the default target
 * @param active whether this target is currently active
 */
public record TargetOptionResponse(
        long id,
        String name,
        String kind,
        @JsonProperty("is_default") boolean isDefault,
        boolean active) {

    /**
     * Maps a domain {@link TargetOption} to its wire representation.
     *
     * @param option domain target option
     * @return wire target option response
     */
    public static TargetOptionResponse from(final TargetOption option) {
        return new TargetOptionResponse(
                option.id(),
                option.name(),
                option.kind().name(),
                option.isDefault(),
                option.active());
    }
}
