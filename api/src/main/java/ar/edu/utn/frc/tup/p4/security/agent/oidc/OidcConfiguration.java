package ar.edu.utn.frc.tup.p4.security.agent.oidc;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.Clock;
import java.util.Map;

/**
 * Spring configuration providing OIDC JWKS and token validation beans.
 */
@Configuration
@EnableConfigurationProperties({JwksProperties.class, OidcProperties.class})
public class OidcConfiguration {

    /**
     * @param properties the OIDC configuration properties
     * @param mapper the Jackson mapper
     * @return the remote JWKS fetcher adapter
     */
    @Bean
    public JwksFetcher jwksFetcher(final JwksProperties properties, final ObjectMapper mapper) {
        return new GitHubJwksClient(properties.jwksUri(),
                GitHubJwksClient.createDefaultHttpReader(),
                mapper);
    }

    /**
     * @param fetcher the remote JWKS fetcher
     * @param properties the OIDC configuration properties
     * @param clock the application shared time source
     * @return the reloadable JWKS cache
     */
    @Bean
    public JwksKeyProvider jwksKeyProvider(final JwksFetcher fetcher,
                                           final JwksProperties properties,
                                           final Clock clock) {
        return new ReloadableJwksCache(fetcher, properties.minRefreshCooldownDuration(),
                ReloadableJwksCache.DEFAULT_FAILURE_BACKOFF,
                ReloadableJwksCache.DEFAULT_LOCK_TIMEOUT,
                properties.cacheTtlDuration(),
                Map.of(),
                clock);
    }

    /**
     * @param keyProvider the JWKS key provider
     * @return a runner that downloads the keys at startup
     *         (off with {@code app.security.oidc.warm-up-enabled=false})
     */
    @Bean
    @ConditionalOnProperty(name = "app.security.oidc.warm-up-enabled", havingValue = "true",
            matchIfMissing = true)
    public ApplicationRunner jwksWarmUp(final JwksKeyProvider keyProvider) {
        return args -> {
            if (keyProvider instanceof ReloadableJwksCache cache) {
                cache.preload();
            }
        };
    }

    /**
     * @param keyProvider the JWKS key provider
     * @param properties the OIDC token claims configuration properties
     * @param mapper Jackson JSON mapper
     * @param clock the application shared time source
     * @return the OIDC token validator
     */
    @Bean
    public OidcTokenValidator oidcTokenValidator(final JwksKeyProvider keyProvider,
                                                 final OidcProperties properties,
                                                 final ObjectMapper mapper,
                                                 final Clock clock) {
        return new OidcTokenValidator(keyProvider, properties, mapper, clock);
    }
}
