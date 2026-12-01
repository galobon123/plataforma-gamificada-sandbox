package ar.edu.utn.frc.tup.p4.testbuilder;

import ar.edu.utn.frc.tup.p4.security.agent.oidc.OidcToken;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;

class OidcTokenTestBuilderTest {

    @Test
    @DisplayName("anOidcToken builds a valid GitHub Actions token representation")
    void buildsValidToken() {
        final OidcToken token = OidcTokenTestBuilder.anOidcToken()
                .withRun("555123", "2")
                .withRepository("my-org/my-pipeline")
                .withClaim("custom_claim", "custom_val")
                .build();

        assertThat(token.runId()).isEqualTo("555123");
        assertThat(token.runAttempt()).isEqualTo("2");
        assertThat(token.repository()).isEqualTo("my-org/my-pipeline");
        assertThat(token.claims()).containsEntry("custom_claim", "custom_val");
        assertThat(token.expiresAt()).isAfter(Instant.now());
    }

    @Test
    @DisplayName("anExpiredToken builds a token with expiration in the past")
    void buildsExpiredToken() {
        final OidcToken token = OidcTokenTestBuilder.anExpiredToken().build();

        assertThat(token.expiresAt()).isBefore(Instant.now());
    }
}
