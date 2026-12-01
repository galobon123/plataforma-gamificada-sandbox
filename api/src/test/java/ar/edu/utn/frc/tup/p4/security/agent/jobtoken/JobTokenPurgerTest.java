package ar.edu.utn.frc.tup.p4.security.agent.jobtoken;

import org.junit.jupiter.api.Test;

import java.time.Duration;

import static ar.edu.utn.frc.tup.p4.security.agent.jobtoken.JobTokenTestSupport.NOW;
import static ar.edu.utn.frc.tup.p4.security.agent.jobtoken.JobTokenTestSupport.fixedClock;
import static ar.edu.utn.frc.tup.p4.security.agent.jobtoken.JobTokenTestSupport.properties;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

class JobTokenPurgerTest {

    @Test
    void purgesTheTokensExpiredBeforeTheGracePeriod() {
        final JobTokenStore store = mock(JobTokenStore.class);

        new JobTokenPurger(store, properties(), fixedClock()).purge();

        verify(store).purgeExpired(NOW.minus(Duration.ofHours(24)));
    }
}
