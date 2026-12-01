package ar.edu.utn.frc.tup.p4.executions.adapter.controller;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;

/**
 * 202 Accepted response of the dry-run (HU-9.2-T2).
 *
 * @param dryRunId dry-run identifier
 * @param status technical status of the dry-run
 * @param configSha256 SHA-256 of the submitted grading.yml, omitted when null
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record DryRunAcceptedResponse(
        @JsonProperty("dry_run_id") String dryRunId,
        String status,
        @JsonProperty("config_sha256") String configSha256) {
}
