package ar.edu.utn.frc.tup.p4.security.agent.oidc;

import ar.edu.utn.frc.tup.p4.shared.config.ClockConfig;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import java.time.Clock;
import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;

class OidcConfigurationIntegrationTest {

    private static final String TRUSTED_REPOSITORY = "app.security.oidc.expected-repository=org/pipeline";
    private static final String TRUSTED_WORKFLOW =
            "app.security.oidc.expected-job-workflow-ref=org/pipeline/.github/workflows/grade.yml@refs/heads/main";
    private static final String[] IDS = {
        "app.security.oidc.expected-repository-id=88888888",
        "app.security.oidc.expected-repository-owner-id=99999999"};

    private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
            .withUserConfiguration(ClockConfig.class, OidcConfiguration.class)
            .withBean(ObjectMapper.class, ObjectMapper::new);

    @Test
    @DisplayName("Falla al arrancar el contexto si faltan expected-repository-id o expected-repository-owner-id")
    void contextFailsWhenMandatoryRepositoryIdsAreMissing() {
        contextRunner.withPropertyValues(TRUSTED_REPOSITORY, TRUSTED_WORKFLOW).run(context -> {
            assertThat(context).hasFailed();
            assertThat(context.getStartupFailure())
                    .hasRootCauseInstanceOf(IllegalArgumentException.class)
                    .rootCause()
                    .hasMessageContaining("expected-repository-id must not be null or blank");
        });
    }

    @Test
    @DisplayName("Falla al arrancar si no se configura el repositorio o el workflow de confianza")
    void contextFailsWhenTheTrustedRepositoryOrWorkflowIsMissing() {
        contextRunner.withPropertyValues(TRUSTED_WORKFLOW, IDS[0], IDS[1]).run(context -> {
            assertThat(context).hasFailed();
            assertThat(context.getStartupFailure()).rootCause()
                    .hasMessageContaining("expected-repository must not be null or blank");
        });
        contextRunner.withPropertyValues(TRUSTED_REPOSITORY, IDS[0], IDS[1]).run(context -> {
            assertThat(context).hasFailed();
            assertThat(context.getStartupFailure()).rootCause()
                    .hasMessageContaining("expected-job-workflow-ref must not be null or blank");
        });
    }

    @Test
    @DisplayName("Registra beans OIDC inyectando el Clock existente sin colisión de nombres de beans")
    void registersOidcBeansWithExistingClock() {
        contextRunner
                .withPropertyValues(TRUSTED_REPOSITORY, TRUSTED_WORKFLOW, IDS[0], IDS[1])
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context).hasSingleBean(Clock.class);
                    assertThat(context).hasSingleBean(JwksProperties.class);
                    assertThat(context).hasSingleBean(OidcProperties.class);
                    assertThat(context).hasSingleBean(JwksFetcher.class);
                    assertThat(context).hasSingleBean(JwksKeyProvider.class);
                    assertThat(context).hasSingleBean(OidcTokenValidator.class);
                    assertThat(context.getBean(JwksFetcher.class)).isInstanceOf(GitHubJwksClient.class);
                    assertThat(context.getBean(JwksKeyProvider.class)).isInstanceOf(ReloadableJwksCache.class);
                });
    }

    @Test
    @DisplayName("Aplica propiedades configuradas a los beans de OIDC y claims")
    void appliesConfiguredProperties() {
        contextRunner
                .withPropertyValues(
                        "app.security.oidc.jwks-uri=https://custom.example.com/jwks",
                        "app.security.oidc.min-refresh-cooldown-seconds=15",
                        "app.security.oidc.cache-ttl-seconds=1800",
                        "app.security.oidc.expected-audience=custom-aud",
                        "app.security.oidc.expected-repository=custom-org/custom-repo",
                        "app.security.oidc.expected-repository-id=11223344",
                        "app.security.oidc.expected-repository-owner-id=55667788",
                        "app.security.oidc.expected-ref=refs/heads/custom-branch",
                        "app.security.oidc.expected-job-workflow-ref=custom-org/custom-repo/.github/workflows/custom.yml@refs/heads/custom-branch",
                        "app.security.oidc.clock-skew-seconds=60"
                )
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    final JwksProperties jwksProps = context.getBean(JwksProperties.class);
                    assertThat(jwksProps.jwksUri().toString()).isEqualTo("https://custom.example.com/jwks");
                    assertThat(jwksProps.minRefreshCooldownSeconds()).isEqualTo(15L);
                    assertThat(jwksProps.cacheTtlSeconds()).isEqualTo(1800L);
                    assertThat(jwksProps.cacheTtlDuration()).isEqualTo(Duration.ofSeconds(1800));

                    final OidcProperties oidcProps = context.getBean(OidcProperties.class);
                    assertThat(oidcProps.expectedAudience()).isEqualTo("custom-aud");
                    assertThat(oidcProps.expectedRepository()).isEqualTo("custom-org/custom-repo");
                    assertThat(oidcProps.expectedRepositoryId()).isEqualTo("11223344");
                    assertThat(oidcProps.expectedRepositoryOwnerId()).isEqualTo("55667788");
                    assertThat(oidcProps.expectedRef()).isEqualTo("refs/heads/custom-branch");
                    assertThat(oidcProps.expectedJobWorkflowRef())
                            .isEqualTo("custom-org/custom-repo/.github/workflows/custom.yml@refs/heads/custom-branch");
                    assertThat(oidcProps.clockSkewSeconds()).isEqualTo(60L);
                    assertThat(oidcProps.clockSkewDuration()).isEqualTo(Duration.ofSeconds(60));
                });
    }
}
