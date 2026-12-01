package ar.edu.utn.frc.tup.p4.security.agent;

import ar.edu.utn.frc.tup.p4.security.agent.oidc.InvalidTokenException;
import ar.edu.utn.frc.tup.p4.security.agent.oidc.OidcToken;
import ar.edu.utn.frc.tup.p4.security.agent.oidc.OidcTokenValidator;
import ar.edu.utn.frc.tup.p4.security.agent.oidc.TokenExpiredException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class OidcAgentAuthenticatorTest {

    private static final String RAW_TOKEN = "signed.jwt.token";
    private static final String HEADER = "Bearer " + RAW_TOKEN;

    private final OidcTokenValidator validator = mock(OidcTokenValidator.class);
    private final OidcAgentAuthenticator authenticator = new OidcAgentAuthenticator(validator);

    @Test
    @DisplayName("Un token valido devuelve la identidad de la corrida con run_id y run_attempt")
    void validTokenReturnsTheRunIdentity() {
        when(validator.validate(RAW_TOKEN)).thenReturn(token("123456789", "2"));

        assertThat(authenticator.authenticate(HEADER)).isEqualTo(new AgentIdentity("123456789", 2));
    }

    @Test
    @DisplayName("El esquema Bearer no distingue mayusculas (RFC 7235)")
    void bearerSchemeIsCaseInsensitive() {
        when(validator.validate(RAW_TOKEN)).thenReturn(token("123456789", "2"));

        assertThat(authenticator.authenticate("bearer " + RAW_TOKEN)).isEqualTo(new AgentIdentity("123456789", 2));
    }

    @Test
    @DisplayName("Sin header Authorization se rechaza sin consultar al validador")
    void missingHeaderIsRejectedWithoutCallingTheValidator() {
        assertThatThrownBy(() -> authenticator.authenticate(null)).isInstanceOf(InvalidTokenException.class);

        verifyNoInteractions(validator);
    }

    @Test
    @DisplayName("Un header que no usa el esquema Bearer se rechaza sin consultar al validador")
    void nonBearerSchemeIsRejectedWithoutCallingTheValidator() {
        assertThatThrownBy(() -> authenticator.authenticate("signed.jwt.token"))
                .isInstanceOf(InvalidTokenException.class);
        assertThatThrownBy(() -> authenticator.authenticate("Basic dXNlcjpwYXNz"))
                .isInstanceOf(InvalidTokenException.class);

        verifyNoInteractions(validator);
    }

    @Test
    @DisplayName("Un header con solo el esquema Bearer y sin token se rechaza sin consultar al validador")
    void bearerWithoutTokenIsRejectedWithoutCallingTheValidator() {
        assertThatThrownBy(() -> authenticator.authenticate("Bearer   ")).isInstanceOf(InvalidTokenException.class);

        verifyNoInteractions(validator);
    }

    @Test
    @DisplayName("Un token sin run_id se rechaza")
    void tokenWithoutRunIdIsRejected() {
        when(validator.validate(RAW_TOKEN)).thenReturn(token(null, "1"));

        assertThatThrownBy(() -> authenticator.authenticate(HEADER)).isInstanceOf(InvalidTokenException.class);
    }

    @Test
    @DisplayName("Un run_attempt ausente, no numerico o no positivo se rechaza")
    void invalidRunAttemptIsRejected() {
        for (final String attempt : new String[] {null, "", "x", "0", "-1"}) {
            when(validator.validate(RAW_TOKEN)).thenReturn(token("123", attempt));

            assertThatThrownBy(() -> authenticator.authenticate(HEADER))
                    .as("run_attempt=%s", attempt)
                    .isInstanceOf(InvalidTokenException.class);
        }
    }

    @Test
    @DisplayName("Los errores del validador se propagan sin traducirse")
    void validatorFailuresPropagate() {
        when(validator.validate(anyString())).thenThrow(new TokenExpiredException("expired"));

        assertThatThrownBy(() -> authenticator.authenticate(HEADER)).isInstanceOf(TokenExpiredException.class);
    }

    private static OidcToken token(final String runId, final String runAttempt) {
        return new OidcToken("repo:o/r:ref:refs/heads/main", "o/r", "refs/heads/main", "o/r/.github/workflows/g.yml@refs/heads/main",
                runId, runAttempt, "actor", Instant.parse("2026-10-08T12:05:00Z"),
                Instant.parse("2026-10-08T12:00:00Z"), Map.of());
    }
}
