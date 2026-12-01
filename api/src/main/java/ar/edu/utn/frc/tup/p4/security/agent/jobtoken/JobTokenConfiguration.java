package ar.edu.utn.frc.tup.p4.security.agent.jobtoken;

import ar.edu.utn.frc.tup.p4.security.agent.OidcAgentAuthenticator;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.util.Optional;

/**
 * Wiring of the per-job token beans. Off unless the enabled property
 * of app.security.agent-job-token is true, so the api boots without a key.
 */
@Configuration
@ConditionalOnProperty(name = "app.security.agent-job-token.enabled", havingValue = "true")
@EnableConfigurationProperties(JobTokenProperties.class)
public class JobTokenConfiguration {

    /**
     * @param properties token configuration
     * @param mapper JSON mapper
     * @param clock shared time source
     * @return the token signer and verifier
     */
    @Bean
    public JobTokenCodec jobTokenCodec(final JobTokenProperties properties, final ObjectMapper mapper,
                                       final Clock clock) {
        return new JobTokenCodec(properties, mapper, clock);
    }

    /**
     * @param jdbc database access
     * @return the token registry
     */
    @Bean
    public JobTokenStore jobTokenStore(final JdbcTemplate jdbc) {
        return new JdbcJobTokenStore(jdbc);
    }

    /**
     * @param codec token signer
     * @param store token registry
     * @param txManager transaction manager
     * @param properties token configuration
     * @param clock shared time source
     * @return the token issuer
     */
    @Bean
    public JobTokenIssuer jobTokenIssuer(final JobTokenCodec codec, final JobTokenStore store,
                                         final PlatformTransactionManager txManager,
                                         final JobTokenProperties properties, final Clock clock) {
        return new JobTokenIssuer(codec, store, new TransactionTemplate(txManager), properties, clock);
    }

    /**
     * @param store token registry
     * @param properties token configuration
     * @param clock shared time source
     * @return the scheduled purger
     */
    @Bean
    public JobTokenPurger jobTokenPurger(final JobTokenStore store, final JobTokenProperties properties,
                                         final Clock clock) {
        return new JobTokenPurger(store, properties, clock);
    }

    /**
     * @return a resolver that knows no run, so the identity is the job itself
     */
    @Bean
    @ConditionalOnMissingBean
    public AgentRunIdentityResolver agentRunIdentityResolver() {
        return jobId -> Optional.empty();
    }

    /**
     * @param codec token verifier
     * @param store token registry
     * @param resolver tells the run identity of a job
     * @param properties token configuration
     * @param clock shared time source
     * @return the authenticator of the per-job token
     */
    @Bean
    public JobTokenAgentAuthenticator jobTokenAgentAuthenticator(final JobTokenCodec codec,
            final JobTokenStore store, final AgentRunIdentityResolver resolver,
            final JobTokenProperties properties, final Clock clock) {
        return new JobTokenAgentAuthenticator(codec, store, resolver, properties, clock);
    }

    /**
     * @param jobTokens authenticator of the per-job token
     * @param oidc authenticator of the GitHub Actions token
     * @param mapper JSON mapper
     * @return the authenticator the agent chain uses while the flag is on
     */
    @Bean
    @Primary
    public DelegatingAgentAuthenticator delegatingAgentAuthenticator(
            final JobTokenAgentAuthenticator jobTokens, final OidcAgentAuthenticator oidc,
            final ObjectMapper mapper) {
        return new DelegatingAgentAuthenticator(jobTokens, oidc, mapper);
    }
}
