package ar.edu.utn.frc.tup.p4.grading.adapter.github;

import ar.edu.utn.frc.tup.p4.grading.domain.port.GitHubContentsClient;
import ar.edu.utn.frc.tup.p4.grading.domain.port.GitHubTokenProvider;
import ar.edu.utn.frc.tup.p4.authz.ServiceTokenProvider;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import static org.assertj.core.api.Assertions.assertThat;

/** Spring wiring: explicit local static credential or the normal M2M credential. */
class GitHubConfigurationTest {

    private static final String STATIC_TOKEN = "app.github.token=ghs_secret-token-123";

    private static final String[] PRACTICAL = {
            "app.github.practical.enabled=true",
            "app.github.practical.gateway-url=https://gateway.example",
            "app.github.practical.scope=agreed.scope"
    };

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withUserConfiguration(GitHubConfiguration.class)
            .withBean(ServiceTokenProvider.class, () -> (audience, scopes, onBehalfOf, organizationId)
                    -> "test-service-token");

    @ParameterizedTest
    @ValueSource(strings = {"dev", "test"})
    void staticProviderAndClientExistUnderAnExplicitLocalProfile(final String profile) {
        runner.withInitializer(context -> context.getEnvironment().setActiveProfiles(profile))
                .withPropertyValues(STATIC_TOKEN)
                .run(context -> assertThat(context)
                        .hasSingleBean(GitHubTokenProvider.class)
                        .hasBean("configGitHubTokenProvider")
                        .hasSingleBean(GitHubContentsClient.class)
                        .hasBean("githubContentsClientHttp"));
    }

    @Test
    void staticTokenAloneWithoutALocalProfileIsDenied() {
        runner.withPropertyValues(STATIC_TOKEN)
                .run(context -> assertThat(context)
                        .doesNotHaveBean(GitHubTokenProvider.class)
                        .doesNotHaveBean(GitHubContentsClient.class));
    }

    @Test
    void noProviderNorClientWithoutAnyCredential() {
        runner.run(context -> assertThat(context)
                .doesNotHaveBean(GitHubTokenProvider.class)
                .doesNotHaveBean(GitHubContentsClient.class));
    }

    @Test
    void m2mProviderAndClientExistWithoutStaticToken() {
        runner.withPropertyValues(PRACTICAL)
                .run(context -> assertThat(context)
                        .hasSingleBean(GitHubTokenProvider.class)
                        .hasBean("practicalGitHubTokenProvider")
                        .doesNotHaveBean("configGitHubTokenProvider")
                        .hasSingleBean(GitHubContentsClient.class)
                        .hasBean("githubContentsClientHttp"));
    }

    @Test
    void m2mWinsOverAStaticTokenWhenBothAreConfigured() {
        runner.withInitializer(context -> context.getEnvironment().setActiveProfiles("test"))
                .withPropertyValues(PRACTICAL)
                .withPropertyValues(STATIC_TOKEN)
                .run(context -> assertThat(context)
                        .hasSingleBean(GitHubTokenProvider.class)
                        .hasBean("practicalGitHubTokenProvider")
                        .doesNotHaveBean("configGitHubTokenProvider"));
    }

    @Test
    void productionCannotSelectTheStaticToken() {
        runner.withInitializer(context -> context.getEnvironment().setActiveProfiles("prod"))
                .withPropertyValues(STATIC_TOKEN)
                .run(context -> assertThat(context)
                        .doesNotHaveBean(GitHubTokenProvider.class)
                        .doesNotHaveBean(GitHubContentsClient.class));
    }

    @ParameterizedTest
    @ValueSource(strings = {"prod,dev", "prod,test"})
    void mixedProductionProfileCannotSelectTheStaticTokenWhenM2mIsDisabled(final String profiles) {
        runner.withInitializer(context -> context.getEnvironment()
                        .setActiveProfiles(profiles.split(",")))
                .withPropertyValues("app.github.practical.enabled=false", STATIC_TOKEN)
                .run(context -> assertThat(context)
                        .doesNotHaveBean(GitHubTokenProvider.class)
                        .doesNotHaveBean(GitHubContentsClient.class));
    }

    @ParameterizedTest
    @ValueSource(strings = {"prod,dev", "prod,test"})
    void mixedProductionProfileCannotSelectTheStaticTokenWhenM2mIsMissing(final String profiles) {
        runner.withInitializer(context -> context.getEnvironment()
                        .setActiveProfiles(profiles.split(",")))
                .withPropertyValues(STATIC_TOKEN)
                .run(context -> assertThat(context)
                        .doesNotHaveBean(GitHubTokenProvider.class)
                        .doesNotHaveBean(GitHubContentsClient.class));
    }

    @ParameterizedTest
    @ValueSource(strings = {"prod,dev", "prod,test"})
    void mixedProductionProfileUsesM2mAndNeverTheStaticToken(final String profiles) {
        runner.withInitializer(context -> context.getEnvironment()
                        .setActiveProfiles(profiles.split(",")))
                .withPropertyValues(PRACTICAL)
                .withPropertyValues(STATIC_TOKEN)
                .run(context -> assertThat(context)
                        .hasSingleBean(GitHubTokenProvider.class)
                        .hasBean("practicalGitHubTokenProvider")
                        .doesNotHaveBean("configGitHubTokenProvider")
                        .hasSingleBean(GitHubContentsClient.class)
                        .hasBean("githubContentsClientHttp"));
    }

    @Test
    void productionUsesM2mWithoutAStaticToken() {
        runner.withInitializer(context -> context.getEnvironment().setActiveProfiles("prod"))
                .withPropertyValues(PRACTICAL)
                .run(context -> assertThat(context)
                        .hasBean("practicalGitHubTokenProvider")
                        .hasBean("githubContentsClientHttp")
                        .doesNotHaveBean("configGitHubTokenProvider"));
    }

    @Test
    void mixedProductionProfileFailsStartupWhenM2mConfigurationIsMissing() {
        runner.withInitializer(context -> context.getEnvironment()
                        .setActiveProfiles("prod", "dev"))
                .withPropertyValues("app.github.practical.enabled=true", STATIC_TOKEN)
                .run(context -> {
                    assertThat(context).hasFailed();
                    assertThat(context.getStartupFailure()).rootCause()
                            .hasMessageContaining("gateway-url must not be blank");
                });
    }
}
