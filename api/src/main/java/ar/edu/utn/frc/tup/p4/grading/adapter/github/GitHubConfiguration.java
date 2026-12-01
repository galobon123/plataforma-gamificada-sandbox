package ar.edu.utn.frc.tup.p4.grading.adapter.github;

import ar.edu.utn.frc.tup.p4.grading.domain.port.GitHubContentsClient;
import ar.edu.utn.frc.tup.p4.grading.domain.port.GitHubTokenProvider;
import ar.edu.utn.frc.tup.p4.authz.ServiceTokenProvider;
import java.time.Duration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;

/**
 * Spring wiring for GitHub tarball credentials. The normal and production path
 * is service-to-service: the Sandbox obtains a gateway token and then one
 * read-only installation token per repository from Practical. A static token
 * remains available only under the explicit dev/test profiles (local/demo/test)
 * and is excluded whenever {@code prod} is active, even in mixed profiles;
 * there is no fallback from M2M to it and no implicit profile-less static mode.
 */
@Configuration
@EnableConfigurationProperties({GitHubProperties.class, PracticalGitHubTokenProperties.class})
public class GitHubConfiguration {

    /**
     * Explicit local/demo/test credential. It is not selected in production,
     * including mixed profiles such as {@code prod,dev} or {@code prod,test},
     * and it is not selected while the M2M source is enabled.
     */
    @Configuration
    @Profile("!prod & (dev | test)")
    @ConditionalOnProperty(prefix = "app.github", name = "token")
    static class StaticTokenConfiguration {

        /**
         * @param properties the GitHub configuration
         * @return the static local/demo token provider
         */
        @Bean
        @ConditionalOnProperty(prefix = "app.github.practical", name = "enabled",
                havingValue = "false", matchIfMissing = true)
        public GitHubTokenProvider configGitHubTokenProvider(final GitHubProperties properties) {
            return new ConfigGitHubTokenProvider(properties);
        }

        /**
         * @param properties the GitHub configuration
         * @param provider the per-repo token provider
         * @return the real tarball downloader
         */
        @Bean
        @ConditionalOnProperty(prefix = "app.github.practical", name = "enabled",
                havingValue = "false", matchIfMissing = true)
        public GitHubContentsClient githubContentsClientHttp(final GitHubProperties properties,
                final GitHubTokenProvider provider) {
            return contentsClient(properties, provider);
        }
    }

    /**
     * Normal and production path: gateway service token plus one Practical
     * installation token per repository.
     */
    @Configuration
    @ConditionalOnProperty(prefix = "app.github.practical", name = "enabled", havingValue = "true")
    static class PracticalTokenConfiguration {

        /**
         * @param tokens shared tenant-aware authz starter service-token provider
         * @param properties the Practical token settings
         * @return the per-repo installation token provider
         */
        @Bean
        public GitHubTokenProvider practicalGitHubTokenProvider(final ServiceTokenProvider tokens,
                final PracticalGitHubTokenProperties properties) {
            return new PracticalGitHubTokenProvider(tokens, properties);
        }

        /**
         * @param properties the GitHub configuration
         * @param provider the per-repo token provider
         * @return the real tarball downloader
         */
        @Bean
        public GitHubContentsClient githubContentsClientHttp(final GitHubProperties properties,
                final GitHubTokenProvider provider) {
            return contentsClient(properties, provider);
        }
    }

    private static GitHubContentsClient contentsClient(final GitHubProperties properties,
            final GitHubTokenProvider provider) {
        return new GitHubContentsClientHttp(properties.apiBaseUrl(),
                properties.maxTarballBytes(), Duration.ofMillis(properties.timeoutMs()), provider,
                null, properties.allowInsecureHttp());
    }
}
