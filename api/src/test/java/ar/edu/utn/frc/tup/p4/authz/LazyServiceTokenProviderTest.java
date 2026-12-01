package ar.edu.utn.frc.tup.p4.authz;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

import ar.edu.utn.frc.tup.p4.security.RoleProperties;
import ar.edu.utn.frc.tup.p4.shared.errors.ProblemFactory;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Clock;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.WebApplicationContextRunner;

/**
 * The starter builds its service token provider eagerly and rejects blank credentials at context startup. Sandbox
 * must start without a client secret and fail only when a token is actually requested.
 */
class LazyServiceTokenProviderTest {

    private final WebApplicationContextRunner runner = new WebApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(AuthzAutoConfiguration.class))
            .withUserConfiguration(SandboxAuthzConfiguration.class)
            .withBean(RoleProperties.class, () -> new RoleProperties(List.of("PROFESSOR"), List.of("ADMIN")))
            .withBean(ProblemFactory.class, () -> new ProblemFactory(Clock.systemUTC()))
            .withBean(PermissionSource.class, () -> mock(PermissionSource.class))
            .withBean(SimpleMeterRegistry.class)
            .withPropertyValues(
                    "authz.mode=off",
                    "authz.service-token.url=http://localhost:1",
                    "authz.service-token.client-id=sandbox-service");

    @Test
    void contextStartsWithABlankClientSecret() {
        runner.withPropertyValues("authz.service-token.client-secret=").run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context).hasSingleBean(ServiceTokenProvider.class);
        });
    }

    @Test
    void requestingATokenWithABlankClientSecretIsUnavailable() {
        runner.withPropertyValues("authz.service-token.client-secret=").run(context -> {
            final ServiceTokenProvider provider = context.getBean(ServiceTokenProvider.class);
            assertThatThrownBy(() -> provider.token("users", List.of("read"), UUID.randomUUID(), UUID.randomUUID()))
                    .isInstanceOf(ServiceTokenUnavailableException.class);
        });
    }

    @Test
    void contextStartsWithBlankUrlAndClientId() {
        runner.withPropertyValues(
                "authz.service-token.url=", "authz.service-token.client-id=",
                "authz.service-token.client-secret=").run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context).hasSingleBean(ServiceTokenProvider.class);
                });
    }

    @Test
    void withCredentialsTheStartersHttpProviderIsBuiltOnDemand() {
        runner.withPropertyValues("authz.service-token.client-secret=s3cret").run(context -> {
            assertThat(context).hasNotFailed();
            final LazyServiceTokenProvider provider =
                    (LazyServiceTokenProvider) context.getBean(ServiceTokenProvider.class);
            assertThat(provider.delegate()).isInstanceOf(HttpServiceTokenProvider.class);
            assertThat(provider.delegate()).isSameAs(provider.delegate());
        });
    }

    @Test
    void invalidateDropsTheDelegateSoTheNextTokenRebuildsIt() {
        final AtomicInteger builds = new AtomicInteger();
        final LazyServiceTokenProvider provider = new LazyServiceTokenProvider(() -> {
            builds.incrementAndGet();
            return mock(ServiceTokenProvider.class);
        });
        final ServiceTokenProvider first = provider.delegate();
        assertThat(provider.delegate()).isSameAs(first);
        assertThat(builds).hasValue(1);

        provider.invalidate();

        assertThat(provider.delegate()).isNotSameAs(first);
        assertThat(builds).hasValue(2);
    }

    @Test
    void forwardsOnBehalfOfBeforeOrganizationIdToTheDelegate() {
        final AtomicReference<List<Object>> seen = new AtomicReference<>();
        final ServiceTokenProvider recording = (audience, scopes, onBehalfOf, organizationId) -> {
            seen.set(List.of(audience, scopes, onBehalfOf, organizationId));
            return "service-token";
        };
        final UUID onBehalfOf = UUID.randomUUID();
        final UUID organizationId = UUID.randomUUID();

        final String token = new LazyServiceTokenProvider(() -> recording)
                .token("users", List.of("read"), onBehalfOf, organizationId);

        assertThat(token).isEqualTo("service-token");
        assertThat(seen.get()).containsExactly("users", List.of("read"), onBehalfOf, organizationId);
    }
}
