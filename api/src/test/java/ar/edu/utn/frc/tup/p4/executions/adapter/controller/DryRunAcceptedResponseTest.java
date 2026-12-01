package ar.edu.utn.frc.tup.p4.executions.adapter.controller;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;

/** HU-9.2-T2: wire shape of the dry-run acceptance response. */
class DryRunAcceptedResponseTest {

    private final JsonMapper httpMapper = JsonMapper.builder().build();

    @Test
    void serializesToSnakeCaseKeys() {
        final JsonNode json = httpMapper.valueToTree(new DryRunAcceptedResponse("dry-1", "QUEUED", "ab12"));

        assertThat(json.propertyNames()).containsExactlyInAnyOrder("dry_run_id", "status", "config_sha256");
        assertThat(json.get("dry_run_id").asString()).isEqualTo("dry-1");
        assertThat(json.get("status").asString()).isEqualTo("QUEUED");
        assertThat(json.get("config_sha256").asString()).isEqualTo("ab12");
    }

    @Test
    void omitsTheConfigShaWhenNull() {
        final JsonNode json = httpMapper.valueToTree(new DryRunAcceptedResponse("dry-1", "QUEUED", null));

        assertThat(json.has("config_sha256")).isFalse();
    }
}
