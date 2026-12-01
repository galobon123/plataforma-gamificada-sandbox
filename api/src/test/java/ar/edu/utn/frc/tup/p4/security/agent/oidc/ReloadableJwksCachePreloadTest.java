package ar.edu.utn.frc.tup.p4.security.agent.oidc;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ReloadableJwksCachePreloadTest {

    private static KeyPair newKeyPair() throws NoSuchAlgorithmException {
        final KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
        generator.initialize(2048);
        return generator.generateKeyPair();
    }

    @Test
    @DisplayName("Tras precalentar, la primera consulta de una clave no sale a buscarla")
    void preloadedKeyIsServedWithoutAnotherFetch() throws Exception {
        final KeyPair pair = newKeyPair();
        final AtomicInteger fetches = new AtomicInteger();
        final JwksFetcher fetcher = () -> {
            fetches.incrementAndGet();
            return Map.of("kid-1", pair.getPublic());
        };
        final ReloadableJwksCache cache = new ReloadableJwksCache(fetcher, Duration.ofSeconds(5));

        cache.preload();

        assertThat(cache.getKey("kid-1")).isEqualTo(pair.getPublic());
        assertThat(fetches).hasValue(1);
    }

    @Test
    @DisplayName("Si GitHub no responde al precalentar, no falla el arranque y la clave se pide despues")
    void preloadFailureDoesNotThrow() {
        final JwksFetcher failing = () -> {
            throw new IllegalStateException("GitHub down");
        };
        final ReloadableJwksCache cache = new ReloadableJwksCache(failing, Duration.ofSeconds(5));

        assertThatCode(cache::preload).doesNotThrowAnyException();
        assertThatThrownBy(() -> cache.getKey("kid-1")).isInstanceOf(JwksUnavailableException.class);
    }
}
