package ar.edu.utn.frc.tup.p4.security.agent.jobtoken;

import ar.edu.utn.frc.tup.p4.security.agent.AgentCall;
import ar.edu.utn.frc.tup.p4.security.agent.AgentIdentity;
import ar.edu.utn.frc.tup.p4.security.agent.oidc.InvalidTokenException;
import ar.edu.utn.frc.tup.p4.security.agent.oidc.TokenExpiredException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static ar.edu.utn.frc.tup.p4.security.agent.jobtoken.JobTokenTestSupport.NOW;
import static ar.edu.utn.frc.tup.p4.security.agent.jobtoken.JobTokenTestSupport.fixedClock;
import static ar.edu.utn.frc.tup.p4.security.agent.jobtoken.JobTokenTestSupport.key;
import static ar.edu.utn.frc.tup.p4.security.agent.jobtoken.JobTokenTestSupport.properties;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class JobTokenAgentAuthenticatorTest {

    private static final long JOB = 42L;
    private static final AgentCall CLAIM = new AgentCall(JOB, true);
    private static final AgentCall FOLLOW_UP = new AgentCall(JOB, false);
    private static final Base64.Encoder B64 = Base64.getUrlEncoder().withoutPadding();

    private final ObjectMapper mapper = new ObjectMapper();
    private final JobTokenCodec codec = new JobTokenCodec(properties(), mapper, fixedClock());
    private final JobTokenStore store = mock(JobTokenStore.class);
    private final AgentRunIdentityResolver resolver = mock(AgentRunIdentityResolver.class);
    private final UUID jti = UUID.randomUUID();
    private JobTokenAgentAuthenticator authenticator;

    @BeforeEach
    void setUp() {
        authenticator = new JobTokenAgentAuthenticator(codec, store, resolver, properties(), fixedClock());
        when(resolver.runIdFor(JOB)).thenReturn(Optional.empty());
        when(store.find(jti)).thenReturn(Optional.of(stored(null, null)));
    }

    private StoredJobToken stored(final Instant usedAt, final Instant revokedAt) {
        return new StoredJobToken(jti, JOB, NOW, NOW.plusSeconds(900), usedAt, revokedAt);
    }

    private String valid() {
        return codec.sign(new JobTokenClaims(jti, JOB, NOW, NOW.plusSeconds(900)));
    }

    private static String bearer(final String token) {
        return "Bearer " + token;
    }

    @Test
    void acceptsAValidTokenAndBuildsTheFallbackIdentity() {
        assertThat(authenticator.authenticate(bearer(valid()), CLAIM))
                .isEqualTo(new AgentIdentity("jenkins:job-42", 1, jti.toString()));
    }

    @Test
    void usesTheRunIdOfTheResolverWhenItHasOne() {
        when(resolver.runIdFor(JOB)).thenReturn(Optional.of("jenkins:grader#7"));

        assertThat(authenticator.authenticate(bearer(valid()), CLAIM).runId()).isEqualTo("jenkins:grader#7");
    }

    @Test
    void rejectsATamperedSignature() {
        final String token = valid();
        assertInvalid(token.substring(0, token.length() - 2) + (token.endsWith("AA") ? "BB" : "AA"), CLAIM);
    }

    @Test
    void rejectsAlgNoneRs256AndHs384() {
        final Map<String, Object> payload = payload();
        assertInvalid(forge(header("none", "sandbox-job+jwt"), payload), CLAIM);
        assertInvalid(forge(header("RS256", "sandbox-job+jwt"), payload), CLAIM);
        assertInvalid(forge(header("HS384", "sandbox-job+jwt"), payload), CLAIM);
    }

    @Test
    void rejectsAnotherTyp() {
        assertInvalid(forge(header("HS256", "JWT"), payload()), CLAIM);
    }

    @Test
    void rejectsAnotherIssuerOrAudience() {
        final Map<String, Object> wrongIssuer = payload();
        wrongIssuer.put("iss", "evil");
        final Map<String, Object> wrongAudience = payload();
        wrongAudience.put("aud", "sandbox-grader");
        assertInvalid(forge(header("HS256", "sandbox-job+jwt"), wrongIssuer), CLAIM);
        assertInvalid(forge(header("HS256", "sandbox-job+jwt"), wrongAudience), CLAIM);
    }

    @Test
    void rejectsAnExpiredTokenAsExpired() {
        final Clock later = Clock.fixed(NOW.plusSeconds(900 + 31), ZoneOffset.UTC);
        final JobTokenAgentAuthenticator late = new JobTokenAgentAuthenticator(
                new JobTokenCodec(properties(), mapper, later), store, resolver, properties(), later);

        assertThatThrownBy(() -> late.authenticate(bearer(valid()), CLAIM))
                .isInstanceOf(TokenExpiredException.class);
    }

    @Test
    void rejectsATokenNotValidYet() {
        final Map<String, Object> payload = payload();
        payload.put("nbf", NOW.plusSeconds(60).getEpochSecond());
        assertInvalid(forge(header("HS256", "sandbox-job+jwt"), payload), CLAIM);
    }

    @Test
    void rejectsAnIssuedAtInTheFuture() {
        final Map<String, Object> payload = payload();
        payload.put("iat", NOW.plusSeconds(60).getEpochSecond());
        assertInvalid(forge(header("HS256", "sandbox-job+jwt"), payload), CLAIM);
    }

    @Test
    void rejectsALifetimeLongerThanTheConfiguredMaximum() {
        final Map<String, Object> payload = payload();
        payload.put("exp", NOW.plusSeconds(3601).getEpochSecond());
        assertInvalid(forge(header("HS256", "sandbox-job+jwt"), payload), CLAIM);
    }

    @Test
    void acceptsALifetimeUpToTheConfiguredMaximum() {
        final Map<String, Object> payload = payload();
        payload.put("exp", NOW.plusSeconds(3600).getEpochSecond());

        assertThat(authenticator.authenticate(bearer(forge(header("HS256", "sandbox-job+jwt"), payload)), CLAIM))
                .isNotNull();
    }

    @Test
    void aTighterMaximumRejectsALifetimeAboveIt() {
        final JobTokenProperties tight = JobTokenTestSupport.withTtlMaxAndMargin(
                Duration.ofMinutes(15), Duration.ofMinutes(30), Duration.ofMinutes(10));
        final JobTokenAgentAuthenticator tightAuthenticator =
                new JobTokenAgentAuthenticator(codec, store, resolver, tight, fixedClock());
        final Map<String, Object> payload = payload();
        payload.put("exp", NOW.plusSeconds(1801).getEpochSecond());

        assertThatThrownBy(() -> tightAuthenticator.authenticate(
                bearer(forge(header("HS256", "sandbox-job+jwt"), payload)), CLAIM))
                .isInstanceOf(InvalidTokenException.class);
    }

    @Test
    void rejectsATokenOfAnotherJobThanTheRoute() {
        assertInvalid(valid(), new AgentCall(43L, true));
    }

    @Test
    void rejectsACallWithoutJobId() {
        assertInvalid(valid(), new AgentCall(null, true));
        assertThatThrownBy(() -> authenticator.authenticate(bearer(valid())))
                .isInstanceOf(InvalidTokenException.class);
    }

    @Test
    void rejectsAnUnknownJti() {
        when(store.find(jti)).thenReturn(Optional.empty());
        assertInvalid(valid(), CLAIM);
    }

    @Test
    void rejectsARevokedToken() {
        when(store.find(jti)).thenReturn(Optional.of(stored(null, NOW)));
        assertInvalid(valid(), CLAIM);
    }

    @Test
    void rejectsARowOfAnotherJob() {
        when(store.find(jti)).thenReturn(Optional.of(
                new StoredJobToken(jti, 7L, NOW, NOW.plusSeconds(900), null, null)));
        assertInvalid(valid(), CLAIM);
    }

    @Test
    void rejectsAUsedTokenOnTheClaimRoute() {
        when(store.find(jti)).thenReturn(Optional.of(stored(NOW, null)));

        assertThatThrownBy(() -> authenticator.authenticate(bearer(valid()), CLAIM))
                .isInstanceOf(TokenAlreadyUsedException.class)
                .hasMessageNotContaining(valid());
    }

    @Test
    void acceptsAUsedTokenOnTheFollowUpRoutes() {
        when(store.find(jti)).thenReturn(Optional.of(stored(NOW, null)));

        assertThat(authenticator.authenticate(bearer(valid()), FOLLOW_UP).tokenId()).isEqualTo(jti.toString());
    }

    @Test
    void theBearerSchemeIsCaseInsensitive() {
        assertThat(authenticator.authenticate("bEaReR " + valid(), CLAIM))
                .isEqualTo(new AgentIdentity("jenkins:job-42", 1, jti.toString()));
    }

    @Test
    void rejectsAHeaderWithoutBearer() {
        assertThatThrownBy(() -> authenticator.authenticate(valid(), CLAIM))
                .isInstanceOf(InvalidTokenException.class);
        assertThatThrownBy(() -> authenticator.authenticate(null, CLAIM))
                .isInstanceOf(InvalidTokenException.class);
        assertThatThrownBy(() -> authenticator.authenticate("Bearer ", CLAIM))
                .isInstanceOf(InvalidTokenException.class);
    }

    @Test
    void rejectsATokenOverTheMaximumLength() {
        assertInvalid("a".repeat(1025) + ".b.c", CLAIM);
    }

    private void assertInvalid(final String token, final AgentCall call) {
        assertThatThrownBy(() -> authenticator.authenticate(bearer(token), call))
                .isInstanceOf(InvalidTokenException.class);
    }

    private Map<String, Object> payload() {
        final Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("iss", "sandbox-service");
        payload.put("aud", JobTokenCodec.AUDIENCE);
        payload.put("sub", "job:" + JOB);
        payload.put("job_id", JOB);
        payload.put("jti", jti.toString());
        payload.put("iat", NOW.getEpochSecond());
        payload.put("nbf", NOW.getEpochSecond());
        payload.put("exp", NOW.plusSeconds(900).getEpochSecond());
        return payload;
    }

    private static Map<String, Object> header(final String alg, final String typ) {
        final Map<String, Object> header = new LinkedHashMap<>();
        header.put("alg", alg);
        header.put("typ", typ);
        header.put("kid", "k1");
        return header;
    }

    private String forge(final Map<String, Object> header, final Map<String, Object> payload) {
        try {
            final String input = B64.encodeToString(mapper.writeValueAsBytes(header)) + "."
                    + B64.encodeToString(mapper.writeValueAsBytes(payload));
            final Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(Base64.getDecoder().decode(key('a', 32)), "HmacSHA256"));
            return input + "." + B64.encodeToString(mac.doFinal(input.getBytes(StandardCharsets.UTF_8)));
        } catch (java.io.IOException | java.security.GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }
}
