package ar.edu.utn.frc.tup.p4.agent.api;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class ApiExceptionTest {

    private static final IOException CAUSE = new IOException("reset");

    @ParameterizedTest
    @ValueSource(ints = {502, 503, 504})
    void aGatewayAnswerIsTransient(int status) {
        assertThat(ApiException.rejected("op", status, null).isTransient()).isTrue();
    }

    @ParameterizedTest
    @ValueSource(ints = {400, 401, 403, 404, 409, 413, 422, 500})
    void anyOtherRejectionIsNot(int status) {
        assertThat(ApiException.rejected("op", status, null).isTransient()).isFalse();
    }

    @Test
    void aTransportFailureOrTimeoutBeforeAnyAnswerIsTransient() {
        assertThat(ApiException.failed(ApiException.Kind.TRANSPORT, "m", CAUSE).isTransient()).isTrue();
        assertThat(ApiException.failed(ApiException.Kind.TIMEOUT, "m", CAUSE).isTransient()).isTrue();
    }

    @Test
    void aStalledBodyAfterADefinitiveStatusIsNot() {
        assertThat(ApiException.failed(ApiException.Kind.TIMEOUT, "m", 409, CAUSE).isTransient()).isFalse();
        assertThat(ApiException.failed(ApiException.Kind.TRANSPORT, "m", 413, CAUSE).isTransient()).isFalse();
    }

    @Test
    void anOversizedAckOrAMissingTokenIsNot() {
        assertThat(ApiException.failed(ApiException.Kind.TOO_LARGE, "m", 200, CAUSE).isTransient()).isFalse();
        assertThat(ApiException.failed(ApiException.Kind.CREDENTIAL, "m", CAUSE).isTransient()).isFalse();
    }

    @Test
    void aStalledBodyAfterAGatewayOr200StatusIsTransient() {
        assertThat(ApiException.failed(ApiException.Kind.TIMEOUT, "m", 502, CAUSE).isTransient()).isTrue();
        assertThat(ApiException.failed(ApiException.Kind.TRANSPORT, "m", 503, CAUSE).isTransient()).isTrue();
        assertThat(ApiException.failed(ApiException.Kind.TIMEOUT, "m", 200, CAUSE).isTransient()).isTrue();
    }

    @Test
    void parseRetryAfterHandlesValidAndInvalidHeaders() {
        assertThat(ApiException.parseRetryAfter("120")).isEqualTo(java.time.Duration.ofSeconds(120));
        assertThat(ApiException.parseRetryAfter("  30  ")).isEqualTo(java.time.Duration.ofSeconds(30));
        assertThat(ApiException.parseRetryAfter(null)).isNull();
        assertThat(ApiException.parseRetryAfter("Wed, 21 Oct 2015 07:28:00 GMT")).isNull();
        assertThat(ApiException.parseRetryAfter("-5")).isNull();
        assertThat(ApiException.parseRetryAfter("12345678901234")).isNull();
    }
}
