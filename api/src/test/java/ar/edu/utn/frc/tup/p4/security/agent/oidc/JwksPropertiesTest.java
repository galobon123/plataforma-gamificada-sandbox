package ar.edu.utn.frc.tup.p4.security.agent.oidc;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.net.URI;
import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class JwksPropertiesTest {

    @Test
    @DisplayName("Valores válidos construyen JwksProperties y retornan las duraciones correctas")
    void validValuesConstructProperties() {
        final URI uri = URI.create("https://custom.jwks.url");
        final JwksProperties properties = new JwksProperties(uri, 10L, 600L);

        assertThat(properties.jwksUri()).isEqualTo(uri);
        assertThat(properties.minRefreshCooldownSeconds()).isEqualTo(10L);
        assertThat(properties.minRefreshCooldownDuration()).isEqualTo(Duration.ofSeconds(10));
        assertThat(properties.cacheTtlSeconds()).isEqualTo(600L);
        assertThat(properties.cacheTtlDuration()).isEqualTo(Duration.ofSeconds(600));
    }

    @Test
    @DisplayName("Rechaza URI nula")
    void rejectsNullUri() {
        assertThatThrownBy(() -> new JwksProperties(null, 5L, 900L))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("jwks-uri");
    }

    @Test
    @DisplayName("Rechaza cooldown menor o igual a cero")
    void rejectsNonPositiveCooldown() {
        final URI uri = URI.create("https://custom.jwks.url");

        assertThatThrownBy(() -> new JwksProperties(uri, 0L, 900L))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("min-refresh-cooldown-seconds");

        assertThatThrownBy(() -> new JwksProperties(uri, -1L, 900L))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("min-refresh-cooldown-seconds");
    }

    @Test
    @DisplayName("Rechaza TTL menor o igual a cero")
    void rejectsNonPositiveCacheTtl() {
        final URI uri = URI.create("https://custom.jwks.url");

        assertThatThrownBy(() -> new JwksProperties(uri, 5L, 0L))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("cache-ttl-seconds");

        assertThatThrownBy(() -> new JwksProperties(uri, 5L, -1L))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("cache-ttl-seconds");
    }
}
