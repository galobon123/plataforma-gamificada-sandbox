package ar.edu.utn.frc.tup.p4.security.agent.jobtoken;

import ar.edu.utn.frc.tup.p4.security.agent.OidcAgentAuthenticator;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;

import java.time.Clock;

import static ar.edu.utn.frc.tup.p4.security.agent.jobtoken.JobTokenTestSupport.key;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class JobTokenConfigurationTest {

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withUserConfiguration(JobTokenConfiguration.class)
            .withBean(Clock.class, Clock::systemUTC)
            .withBean(ObjectMapper.class, ObjectMapper::new)
            .withBean(OidcAgentAuthenticator.class, () -> mock(OidcAgentAuthenticator.class))
            .withBean(JdbcTemplate.class, () -> mock(JdbcTemplate.class))
            .withBean(PlatformTransactionManager.class, () -> mock(PlatformTransactionManager.class));

    @Test
    void createsNoBeansByDefaultAndRequiresNoKey() {
        runner.run(ctx -> assertThat(ctx).hasNotFailed()
                .doesNotHaveBean(JobTokenIssuer.class)
                .doesNotHaveBean(JobTokenStore.class)
                .doesNotHaveBean(JobTokenPurger.class)
                .doesNotHaveBean(JobTokenCodec.class));
    }

    @Test
    void createsNoBeansWhenExplicitlyDisabled() {
        runner.withPropertyValues("app.security.agent-job-token.enabled=false")
                .run(ctx -> assertThat(ctx).doesNotHaveBean(JobTokenIssuer.class));
    }

    @Test
    void createsIssuerStoreAndPurgerWhenEnabled() {
        runner.withPropertyValues("app.security.agent-job-token.enabled=true",
                        "app.security.agent-job-token.active-key-id=k1",
                        "app.security.agent-job-token.keys=k1:" + key('a', 32))
                .run(ctx -> assertThat(ctx).hasNotFailed()
                        .hasSingleBean(JobTokenIssuer.class)
                        .hasSingleBean(JobTokenStore.class)
                        .hasSingleBean(JobTokenPurger.class)
                        .hasSingleBean(JobTokenCodec.class));
    }

    @Test
    void failsToStartWhenEnabledWithoutTheActiveKey() {
        runner.withPropertyValues("app.security.agent-job-token.enabled=true")
                .run(ctx -> assertThat(ctx).hasFailed());
    }
}
