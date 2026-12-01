package ar.edu.utn.frc.tup.p4.sqlcontract;

import com.fasterxml.jackson.annotation.JsonProperty;

/** A service-derived attempt/version context; clients cannot select an official purpose.
 * @param contextId authoritative attempt and version identity
 */
public record SqlCancelVisible(@JsonProperty("context_id") String contextId) {
    /** Validates the bounded service context. */
    public SqlCancelVisible {
        if (contextId == null || contextId.isBlank() || contextId.length() > SqlJson.MAX_CONTEXT_CHARS) {
            throw new IllegalArgumentException("SQL cancellation context is invalid");
        }
    }
}
