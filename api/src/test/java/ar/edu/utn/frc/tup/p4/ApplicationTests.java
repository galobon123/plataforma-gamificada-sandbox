package ar.edu.utn.frc.tup.p4;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.p4.authz.AuthzAutoConfiguration;
import ar.edu.utn.frc.tup.p4.authz.LegacyAuthorization;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.test.context.ActiveProfiles;

@SpringBootTest
@ActiveProfiles("test")
class ApplicationTests {

    @Autowired
    private ApplicationContext context;

    @Test
    void contextLoads() {
    }

    /** The starter shares the base package, so the component scan must leave its auto-configuration alone. */
    @Test
    void starterAutoConfigurationIsLoadedAsAutoConfiguration() {
        assertThat(context.containsBeanDefinition("authzAutoConfiguration")).isFalse();
        assertThat(context.containsBeanDefinition(AuthzAutoConfiguration.class.getName())).isTrue();
    }

    /** Evaluated after the service beans, the starter's defaults back off in favor of Sandbox's role policy. */
    @Test
    void sandboxLegacyAuthorizationIsTheOnlyRolePolicy() {
        assertThat(context.getBeanNamesForType(LegacyAuthorization.class))
                .containsExactly("sandboxLegacyAuthorization");
    }

}
