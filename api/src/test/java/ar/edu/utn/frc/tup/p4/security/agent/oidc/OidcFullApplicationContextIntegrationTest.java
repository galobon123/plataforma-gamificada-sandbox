package ar.edu.utn.frc.tup.p4.security.agent.oidc;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.test.context.ActiveProfiles;

import java.time.Clock;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest
@ActiveProfiles("test")
class OidcFullApplicationContextIntegrationTest {

    @Autowired
    private ApplicationContext applicationContext;

    @Test
    @DisplayName("El contexto completo de Spring Boot arranca sin colisiones de beans (único bean Clock)")
    void fullApplicationContextLoadsOidcBeansWithoutCollisions() {
        assertThat(applicationContext).isNotNull();
        assertThat(applicationContext.getBeansOfType(Clock.class)).hasSize(1);
        assertThat(applicationContext.getBean(OidcProperties.class)).isNotNull();
        assertThat(applicationContext.getBean(JwksProperties.class)).isNotNull();
        assertThat(applicationContext.getBean(JwksFetcher.class)).isNotNull();
        assertThat(applicationContext.getBean(JwksKeyProvider.class)).isNotNull();
        assertThat(applicationContext.getBean(OidcTokenValidator.class)).isNotNull();
        assertThat(applicationContext.containsBean("jwksWarmUp"))
                .as("api tests must not download the GitHub keys at startup")
                .isFalse();
    }
}
