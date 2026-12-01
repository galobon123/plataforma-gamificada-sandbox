package ar.edu.utn.frc.tup.p4.security.agent.jobtoken;

import ar.edu.utn.frc.tup.p4.security.agent.AgentCall;
import ar.edu.utn.frc.tup.p4.security.agent.AgentIdentity;
import ar.edu.utn.frc.tup.p4.security.agent.OidcAgentAuthenticator;
import ar.edu.utn.frc.tup.p4.security.agent.oidc.InvalidTokenException;
import ar.edu.utn.frc.tup.p4.security.agent.oidc.OidcProperties;
import ar.edu.utn.frc.tup.p4.security.agent.oidc.OidcTokenValidator;
import ar.edu.utn.frc.tup.p4.security.agent.oidc.UnknownKeyIdException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.util.Base64;
import java.util.Optional;
import java.util.UUID;

import static ar.edu.utn.frc.tup.p4.security.agent.jobtoken.JobTokenTestSupport.NOW;
import static ar.edu.utn.frc.tup.p4.security.agent.jobtoken.JobTokenTestSupport.fixedClock;
import static ar.edu.utn.frc.tup.p4.security.agent.jobtoken.JobTokenTestSupport.key;
import static ar.edu.utn.frc.tup.p4.security.agent.jobtoken.JobTokenTestSupport.properties;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class DelegatingAgentAuthenticatorTest {

    private static final AgentCall CALL = new AgentCall(42L, true);
    private static final AgentIdentity JOB_IDENTITY = new AgentIdentity("jenkins:job-42", 1, "jti");
    private static final AgentIdentity OIDC_IDENTITY = new AgentIdentity("999", 1);
    private static final Base64.Encoder B64 = Base64.getUrlEncoder().withoutPadding();

    private final ObjectMapper mapper = new ObjectMapper();
    private final JobTokenAgentAuthenticator jobTokens = mock(JobTokenAgentAuthenticator.class);
    private final OidcAgentAuthenticator oidc = mock(OidcAgentAuthenticator.class);
    private final DelegatingAgentAuthenticator delegating = new DelegatingAgentAuthenticator(jobTokens, oidc, mapper);

    private static String token(final String joseHeader) {
        return B64.encodeToString(joseHeader.getBytes(StandardCharsets.UTF_8)) + ".e30.c2ln";
    }

    @Test
    void routesATokenWithTheJobTypToTheJobAuthenticator() {
        final String header = "Bearer " + token("{\"alg\":\"HS256\",\"typ\":\"sandbox-job+jwt\",\"kid\":\"k1\"}");
        when(jobTokens.authenticate(header, CALL)).thenReturn(JOB_IDENTITY);

        assertThat(delegating.authenticate(header, CALL)).isEqualTo(JOB_IDENTITY);
        verifyNoInteractions(oidc);
    }

    @Test
    void routesALowercaseBearerJobTokenToTheJobAuthenticator() {
        final String header = "bearer " + token("{\"alg\":\"HS256\",\"typ\":\"sandbox-job+jwt\",\"kid\":\"k1\"}");
        when(jobTokens.authenticate(header, CALL)).thenReturn(JOB_IDENTITY);

        assertThat(delegating.authenticate(header, CALL)).isEqualTo(JOB_IDENTITY);
        verifyNoInteractions(oidc);
    }

    @Test
    void routesAnyOtherTypToOidc() {
        final String header = "Bearer " + token("{\"alg\":\"RS256\",\"typ\":\"JWT\",\"kid\":\"x\"}");
        when(oidc.authenticate(header, CALL)).thenReturn(OIDC_IDENTITY);

        assertThat(delegating.authenticate(header, CALL)).isEqualTo(OIDC_IDENTITY);
        verifyNoInteractions(jobTokens);
    }

    @Test
    void routesUnreadableHeadersToOidcWhichRejectsThem() {
        when(oidc.authenticate(any(), any(AgentCall.class))).thenThrow(new InvalidTokenException("bad"));

        for (String header : new String[] {null, "Basic abc", "Bearer ", "Bearer a.b.c", "Bearer !!!.b.c",
            "Bearer " + token("not json")}) {
            assertThatThrownBy(() -> delegating.authenticate(header, CALL)).isInstanceOf(InvalidTokenException.class);
        }
        verifyNoInteractions(jobTokens);
    }

    @Test
    void aJobTypWithAnotherAlgIsRejectedWithoutReachingOidc() {
        final JobTokenAgentAuthenticator real = new JobTokenAgentAuthenticator(
                new JobTokenCodec(properties(), mapper, fixedClock()), mock(JobTokenStore.class),
                jobId -> Optional.empty(), properties(), fixedClock());
        final DelegatingAgentAuthenticator routing = new DelegatingAgentAuthenticator(real, oidc, mapper);
        final String header = "Bearer " + token("{\"alg\":\"RS256\",\"typ\":\"sandbox-job+jwt\",\"kid\":\"k1\"}");

        assertThatThrownBy(() -> routing.authenticate(header, CALL)).isInstanceOf(InvalidTokenException.class);
        verifyNoInteractions(oidc);
    }

    @Test
    void aJobTokenAndAnOidcTokenRejectEachOtherWhateverTheRouting() {
        final JobTokenCodec codec = new JobTokenCodec(properties(), mapper, fixedClock());
        final String jobToken = codec.sign(new JobTokenClaims(UUID.randomUUID(), 42L, NOW, NOW.plusSeconds(900)));
        final JobTokenAgentAuthenticator realJob = new JobTokenAgentAuthenticator(codec,
                mock(JobTokenStore.class), jobId -> Optional.empty(), properties(), fixedClock());
        final OidcAgentAuthenticator realOidc = new OidcAgentAuthenticator(realOidcValidator());
        final String oidcShaped = "Bearer " + token("{\"alg\":\"RS256\",\"typ\":\"JWT\",\"kid\":\"x\"}");

        assertThatThrownBy(() -> realOidc.authenticate("Bearer " + jobToken, CALL))
                .isInstanceOf(InvalidTokenException.class);
        assertThatThrownBy(() -> realJob.authenticate(oidcShaped, CALL)).isInstanceOf(InvalidTokenException.class);
    }

    @Test
    void theOneArgumentMethodRoutesWithoutAJob() {
        final String header = "Bearer " + token("{\"alg\":\"HS256\",\"typ\":\"sandbox-job+jwt\",\"kid\":\"k1\"}");
        when(jobTokens.authenticate(header)).thenThrow(new InvalidTokenException("no job"));

        assertThatThrownBy(() -> delegating.authenticate(header)).isInstanceOf(InvalidTokenException.class);
    }

    @Test
    void theBeanOnlyExistsWhenTheFlagIsOn() {
        final ApplicationContextRunner runner = new ApplicationContextRunner()
                .withUserConfiguration(JobTokenConfiguration.class)
                .withBean(Clock.class, Clock::systemUTC)
                .withBean(ObjectMapper.class, ObjectMapper::new)
                .withBean(JdbcTemplate.class, () -> mock(JdbcTemplate.class))
                .withBean(PlatformTransactionManager.class, () -> mock(PlatformTransactionManager.class))
                .withBean(OidcAgentAuthenticator.class, () -> oidc);

        runner.run(ctx -> assertThat(ctx).doesNotHaveBean(DelegatingAgentAuthenticator.class)
                .doesNotHaveBean(JobTokenAgentAuthenticator.class));
        runner.withPropertyValues("app.security.agent-job-token.enabled=true",
                        "app.security.agent-job-token.active-key-id=k1",
                        "app.security.agent-job-token.keys=k1:" + key('a', 32))
                .run(ctx -> assertThat(ctx).hasNotFailed().hasSingleBean(DelegatingAgentAuthenticator.class)
                        .hasSingleBean(AgentRunIdentityResolver.class));
    }

    private OidcTokenValidator realOidcValidator() {
        final OidcProperties oidcProperties = new OidcProperties("https://token.actions.githubusercontent.com",
                "sandbox-grader", "o/r", "refs/heads/main", "o/r/.github/workflows/g.yml@refs/heads/main",
                30L, "1", "2", null, null);
        return new OidcTokenValidator(kid -> {
            throw new UnknownKeyIdException("Unknown key ID");
        }, oidcProperties, mapper, fixedClock());
    }
}
