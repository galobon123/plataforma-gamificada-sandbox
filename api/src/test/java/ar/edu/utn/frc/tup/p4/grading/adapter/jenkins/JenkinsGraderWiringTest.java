package ar.edu.utn.frc.tup.p4.grading.adapter.jenkins;

import ar.edu.utn.frc.tup.p4.grading.domain.port.CredentialResolver;
import ar.edu.utn.frc.tup.p4.grading.domain.port.PipelineTargets;
import ar.edu.utn.frc.tup.p4.security.agent.jobtoken.JobTokenIssuer;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class JenkinsGraderWiringTest {

    @Configuration(proxyBeanMethods = false)
    static class JdbcConfig {

        @Bean
        JdbcTemplate jdbcTemplate() {
            return mock(JdbcTemplate.class);
        }

        @Bean
        PlatformTransactionManager transactionManager() {
            return mock(PlatformTransactionManager.class);
        }

        @Bean
        PipelineTargets pipelineTargets() {
            return mock(PipelineTargets.class);
        }

        @Bean
        CredentialResolver credentialResolver() {
            return mock(CredentialResolver.class);
        }
    }

    @Configuration(proxyBeanMethods = false)
    static class IssuerConfig {

        @Bean
        JobTokenIssuer jobTokenIssuer() {
            return mock(JobTokenIssuer.class);
        }
    }

    private static final String[] ON = {"app.jenkins.enabled=true", "app.jenkins.base-url=https://j.example",
        "app.jenkins.user=bot", "app.jenkins.api-token=secret"};

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withUserConfiguration(JdbcConfig.class, JenkinsEndpointConfiguration.class, JenkinsGrader.class);

    @Test
    void disabledByDefaultRegistersNothing() {
        runner.run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context).doesNotHaveBean(JenkinsGrader.class);
            assertThat(context).doesNotHaveBean(JenkinsProperties.class);
        });
    }

    @Test
    void explicitlyDisabledRegistersNothing() {
        runner.withPropertyValues("app.jenkins.enabled=false").run(context ->
                assertThat(context).hasNotFailed().doesNotHaveBean(JenkinsGrader.class));
    }

    @Test
    void enabledWithTheJobTokenRegistersTheGrader() {
        runner.withUserConfiguration(IssuerConfig.class).withPropertyValues(ON).run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context.getBean(JenkinsGrader.class).kind())
                    .isEqualTo(ar.edu.utn.frc.tup.p4.grading.domain.target.PipelineTargetKind.JENKINS);
        });
    }

    @Test
    void enabledWithTheJobTokenOffFailsTheContext() {
        runner.withPropertyValues(ON).run(context ->
                assertThat(context).hasFailed().getFailure().hasMessageContaining("JobTokenIssuer"));
    }

    @Test
    void enabledWithAMissingValueFailsNamingTheProperty() {
        runner.withUserConfiguration(IssuerConfig.class)
                .withPropertyValues("app.jenkins.enabled=true", "app.jenkins.user=bot", "app.jenkins.api-token=s")
                .run(context -> assertThat(context).hasFailed().getFailure().rootCause()
                        .hasMessageContaining("app.jenkins.base-url"));
    }
}
