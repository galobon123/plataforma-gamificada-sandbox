package ar.edu.utn.frc.tup.p4.agent.credential;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ar.edu.utn.frc.tup.p4.agent.config.AgentConfigException;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** The per-job token comes from the environment once and is never echoed. */
class JobTokenCredentialProviderTest {

    private static final String JWT = "eyJhbGciOiJSUzI1NiJ9.eyJqb2IiOiJqb2ItMSJ9.c2lnbmF0dXJl";

    private static JobTokenCredentialProvider fromValue(String value) throws AgentConfigException {
        return JobTokenCredentialProvider.fromEnvironment(name -> "GRADER_JOB_TOKEN".equals(name) ? value : null);
    }

    @Test
    void returnsTheSameTokenOnEveryCall() throws Exception {
        JobTokenCredentialProvider provider = fromValue(JWT);

        assertThat(provider.token().value()).isEqualTo(JWT);
        assertThat(provider.token()).isEqualTo(provider.token());
    }

    @Test
    void theTokenIsRedactedInToString() throws Exception {
        assertThat(fromValue(JWT).token().toString()).doesNotContain(JWT);
        assertThat(fromValue(JWT).token().toString()).isEqualTo("BearerToken[REDACTED]");
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "   ", "\t", "\n"})
    void bearerTokenRejectsBlankValues(String blank) {
        assertThatThrownBy(() -> new BearerToken(blank))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("token must not be blank");
        assertThatThrownBy(() -> new BearerToken(null))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("token must not be blank");
    }

    @Test
    void aMissingTokenIsAConfigError() {
        assertThatThrownBy(() -> JobTokenCredentialProvider.fromEnvironment(Map.<String, String>of()::get))
                .isInstanceOf(AgentConfigException.class).hasMessageContaining("GRADER_JOB_TOKEN");
    }

    @Test
    void anEmptyTokenIsAConfigError() {
        assertThatThrownBy(() -> fromValue("")).isInstanceOf(AgentConfigException.class)
                .hasMessageContaining("GRADER_JOB_TOKEN");
    }

    @Test
    void aTokenWithControlCharactersIsRefusedWithoutEchoingIt() {
        assertThatThrownBy(() -> fromValue(JWT + "\r\nX-Injected: 1")).isInstanceOf(AgentConfigException.class)
                .hasMessageContaining("GRADER_JOB_TOKEN").message().doesNotContain(JWT);
    }

    @ParameterizedTest
    @ValueSource(strings = {"not-a-jwt", "a.b", "a.b.c.d", "a..c", "a.b.c=", "a b.c.d", "secret-canary.a.b+c"})
    void aValueWithoutTheJwtShapeIsRefusedWithoutEchoingIt(String value) {
        assertThatThrownBy(() -> fromValue(value)).isInstanceOf(AgentConfigException.class)
                .hasMessage("GRADER_JOB_TOKEN is not a JWT");
    }

    @Test
    void aSegmentPastItsLimitIsRefused() {
        String header = "h".repeat(513);

        assertThatThrownBy(() -> fromValue(header + ".p.s")).isInstanceOf(AgentConfigException.class)
                .hasMessage("GRADER_JOB_TOKEN is not a JWT");
    }
}
