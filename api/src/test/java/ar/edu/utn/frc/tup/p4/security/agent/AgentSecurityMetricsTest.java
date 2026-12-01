package ar.edu.utn.frc.tup.p4.security.agent;

import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Unit tests for {@link AgentSecurityMetrics} following TDD discipline.
 */
class AgentSecurityMetricsTest {

    private MeterRegistry meterRegistry;
    private AgentSecurityMetrics metrics;

    @BeforeEach
    void setUp() {
        meterRegistry = new SimpleMeterRegistry();
        metrics = new AgentSecurityMetrics(meterRegistry);
    }

    @Test
    @DisplayName("Superar el límite incrementa el contador security.agent.rate_limited")
    void recordsRateLimitedCounter() {
        metrics.recordRateLimited();
        metrics.recordRateLimited();

        final double count = meterRegistry.get(AgentSecurityMetrics.RATE_LIMITED)
                .counter()
                .count();

        assertThat(count).isEqualTo(2.0);
    }

    @ParameterizedTest(name = "Causa cerrada válida: {0}")
    @ValueSource(strings = {
            AgentSecurityMetrics.CAUSE_MISSING_TOKEN,
            AgentSecurityMetrics.CAUSE_INVALID,
            AgentSecurityMetrics.CAUSE_REVOKED,
            AgentSecurityMetrics.CAUSE_EXPIRED,
            AgentSecurityMetrics.CAUSE_ALREADY_USED,
            AgentSecurityMetrics.CAUSE_UNKNOWN_KEY,
            AgentSecurityMetrics.CAUSE_JWKS_UNAVAILABLE
    })
    @DisplayName("Un token rechazado incrementa su contador con la etiqueta de causa correspondiente")
    void recordsTokenRejectedWithValidClosedCause(final String cause) {
        metrics.recordTokenRejected(cause);

        final double count = meterRegistry.get(AgentSecurityMetrics.TOKEN_REJECTED)
                .tag(AgentSecurityMetrics.TAG_CAUSE, cause)
                .counter()
                .count();

        assertThat(count).isEqualTo(1.0);
    }

    @Test
    @DisplayName("El constructor rechaza un MeterRegistry nulo")
    void constructorRejectsNullRegistry() {
        assertThatThrownBy(() -> new AgentSecurityMetrics(null))
                .isInstanceOf(NullPointerException.class)
                .hasMessageContaining("registry");
    }

    @Test
    @DisplayName("recordTokenRejected rechaza causas nulas o en blanco")
    void recordTokenRejectedRejectsNullOrBlankCause() {
        assertThatThrownBy(() -> metrics.recordTokenRejected(null))
                .isInstanceOf(NullPointerException.class);

        assertThatThrownBy(() -> metrics.recordTokenRejected("   "))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @DisplayName("recordTokenRejected rechaza causas fuera del conjunto cerrado para cuidar la cardinalidad")
    void recordTokenRejectedRejectsUnrecognizedCause() {
        assertThatThrownBy(() -> metrics.recordTokenRejected("student_id_12345"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Unrecognized cause");
    }
}
