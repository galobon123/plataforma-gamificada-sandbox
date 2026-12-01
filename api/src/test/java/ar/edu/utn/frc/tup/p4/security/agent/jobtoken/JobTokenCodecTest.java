package ar.edu.utn.frc.tup.p4.security.agent.jobtoken;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.UUID;

import static ar.edu.utn.frc.tup.p4.security.agent.jobtoken.JobTokenTestSupport.NOW;
import static ar.edu.utn.frc.tup.p4.security.agent.jobtoken.JobTokenTestSupport.fixedClock;
import static ar.edu.utn.frc.tup.p4.security.agent.jobtoken.JobTokenTestSupport.key;
import static ar.edu.utn.frc.tup.p4.security.agent.jobtoken.JobTokenTestSupport.properties;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class JobTokenCodecTest {

    private static final String KEY_A = key('a', 32);
    private static final Base64.Encoder B64 = Base64.getUrlEncoder().withoutPadding();

    private final ObjectMapper mapper = new ObjectMapper();
    private final JobTokenCodec codec = new JobTokenCodec(properties(), mapper, fixedClock());
    private final JobTokenClaims claims = new JobTokenClaims(UUID.randomUUID(), 42L, NOW, NOW.plusSeconds(900));

    @Test
    void roundTripsTheClaims() {
        assertThat(codec.verify(codec.sign(claims))).isEqualTo(claims);
    }

    @Test
    void writesTheExactHeader() {
        final String header = new String(Base64.getUrlDecoder().decode(codec.sign(claims).split("\\.")[0]),
                StandardCharsets.UTF_8);
        assertThat(header).isEqualTo("{\"alg\":\"HS256\",\"typ\":\"sandbox-job+jwt\",\"kid\":\"k1\"}");
    }

    @Test
    void producesThreeUnpaddedUrlSafeParts() {
        assertThat(codec.sign(claims)).matches("[A-Za-z0-9_-]+\\.[A-Za-z0-9_-]+\\.[A-Za-z0-9_-]+");
    }

    @Test
    void rejectsATamperedSignature() {
        final String token = codec.sign(claims);
        final String tampered = token.substring(0, token.length() - 2) + (token.endsWith("AA") ? "BB" : "AA");
        assertInvalid(tampered);
    }

    @Test
    void rejectsATamperedPayload() {
        final String[] parts = codec.sign(claims).split("\\.");
        final String payload = new String(Base64.getUrlDecoder().decode(parts[1]), StandardCharsets.UTF_8)
                .replace("\"job_id\":42", "\"job_id\":43");
        assertInvalid(parts[0] + "." + B64.encodeToString(payload.getBytes(StandardCharsets.UTF_8)) + "." + parts[2]);
    }

    @Test
    void rejectsAlgNone() {
        final String[] parts = codec.sign(claims).split("\\.");
        assertInvalid(headerWith("none") + "." + parts[1] + "." + parts[2]);
        assertInvalid(headerWith("none") + "." + parts[1] + ".");
    }

    @Test
    void rejectsAlgRs256AndHs384EvenWithAValidMac() {
        final String payload = codec.sign(claims).split("\\.")[1];
        assertInvalid(resign(headerWith("RS256"), payload));
        assertInvalid(resign(headerWith("HS384"), payload));
    }

    @Test
    void rejectsPaddingAndWhitespace() {
        final String token = codec.sign(claims);
        assertInvalid(token + "=");
        assertInvalid(token + " ");
        assertInvalid(" " + token);
        assertInvalid(token.replaceFirst("\\.", "=."));
    }

    @Test
    void rejectsMoreThan1024Characters() {
        final String payload = B64.encodeToString(("x".repeat(1100)).getBytes(StandardCharsets.UTF_8));
        assertInvalid(resign(headerWith("HS256"), payload));
    }

    @Test
    void rejectsNullAndMalformedTokens() {
        assertInvalid(null);
        assertInvalid("a.b");
        assertInvalid("a.b.c.d");
        assertInvalid("");
    }

    @Test
    void rejectsAnUnknownKid() {
        final JobTokenCodec other = new JobTokenCodec(properties("k9", "k9:" + key('c', 32)), mapper, fixedClock());
        assertInvalid(other.sign(claims));
    }

    @Test
    void rejectsATokenSignedWithAnotherKeyUnderTheSameKid() {
        final JobTokenCodec other = new JobTokenCodec(properties("k1", "k1:" + key('c', 32)), mapper, fixedClock());
        assertInvalid(other.sign(claims));
    }

    @Test
    void verifiesATokenSignedWithARetiredKeyStillInTheKeyring() {
        final String keys = "k1:" + KEY_A + ",k2:" + key('b', 32);
        final String old = codec.sign(claims);
        final JobTokenCodec rotated = new JobTokenCodec(properties("k2", keys), mapper, fixedClock());
        assertThat(rotated.verify(old)).isEqualTo(claims);
        final String header = new String(Base64.getUrlDecoder().decode(rotated.sign(claims).split("\\.")[0]),
                StandardCharsets.UTF_8);
        assertThat(header).contains("\"kid\":\"k2\"");
    }

    @Test
    void rejectsAnExpiredTokenBeyondTheSkew() {
        final Clock later = Clock.fixed(claims.expiresAt().plusSeconds(31), java.time.ZoneOffset.UTC);
        assertThatThrownBy(() -> new JobTokenCodec(properties(), mapper, later).verify(codec.sign(claims)))
                .isInstanceOf(JobTokenExpiredException.class);
    }

    @Test
    void aTokenNotYetValidIsInvalidButNotExpired() {
        final Clock earlier = Clock.fixed(NOW.minusSeconds(31), java.time.ZoneOffset.UTC);
        assertThatThrownBy(() -> new JobTokenCodec(properties(), mapper, earlier).verify(codec.sign(claims)))
                .isInstanceOf(InvalidJobTokenException.class)
                .isNotInstanceOf(JobTokenExpiredException.class);
    }

    @Test
    void acceptsAnExpiredTokenWithinTheSkew() {
        final Clock later = Clock.fixed(claims.expiresAt().plusSeconds(29), java.time.ZoneOffset.UTC);
        assertThat(new JobTokenCodec(properties(), mapper, later).verify(codec.sign(claims))).isEqualTo(claims);
    }

    @Test
    void rejectsATokenNotYetValidBeyondTheSkew() {
        final Clock earlier = Clock.fixed(NOW.minusSeconds(31), java.time.ZoneOffset.UTC);
        assertThatThrownBy(() -> new JobTokenCodec(properties(), mapper, earlier).verify(codec.sign(claims)))
                .isInstanceOf(InvalidJobTokenException.class);
    }

    @Test
    void rejectsAWrongIssuerAudienceOrSubject() {
        final String[] parts = codec.sign(claims).split("\\.");
        final String payload = new String(Base64.getUrlDecoder().decode(parts[1]), StandardCharsets.UTF_8);
        assertInvalid(resign(parts[0], encode(payload.replace("sandbox-service", "evil"))));
        assertInvalid(resign(parts[0], encode(payload.replace("sandbox-grader-job", "sandbox-grader"))));
        assertInvalid(resign(parts[0], encode(payload.replace("job:42", "job:43"))));
    }

    @Test
    void emitsOnlyTheSpecifiedClaims() throws Exception {
        final String payload = new String(Base64.getUrlDecoder().decode(codec.sign(claims).split("\\.")[1]),
                StandardCharsets.UTF_8);
        assertThat(mapper.readTree(payload).fieldNames()).toIterable()
                .containsExactly("iss", "aud", "sub", "job_id", "jti", "iat", "nbf", "exp");
        assertThat(mapper.readTree(payload).get("exp").asLong() - mapper.readTree(payload).get("iat").asLong())
                .isEqualTo(Duration.ofMinutes(15).toSeconds());
        assertThat(Instant.ofEpochSecond(mapper.readTree(payload).get("nbf").asLong())).isEqualTo(NOW);
    }

    @Test
    void aMissingNullOrNonNumericTimeClaimIsInvalidNeverExpired() {
        final String[] parts = codec.sign(claims).split("\\.");
        final String payload = new String(Base64.getUrlDecoder().decode(parts[1]), StandardCharsets.UTF_8);
        final String exp = "\"exp\":" + claims.expiresAt().getEpochSecond();
        final String iat = "\"iat\":" + NOW.getEpochSecond() + ",";
        final String nbf = "\"nbf\":" + NOW.getEpochSecond() + ",";
        for (final String tampered : new String[] {
            payload.replace(",\"exp\":" + claims.expiresAt().getEpochSecond(), ""),
            payload.replace(exp, "\"exp\":\"" + claims.expiresAt().getEpochSecond() + "\""),
            payload.replace(exp, "\"exp\":null"),
            payload.replace(iat, ""),
            payload.replace(nbf, ""),
            payload.replace(nbf, "\"nbf\":\"x\",")}) {
            assertThat(tampered).isNotEqualTo(payload);
            assertThatThrownBy(() -> codec.verify(resign(parts[0], encode(tampered))))
                    .isInstanceOf(InvalidJobTokenException.class)
                    .isNotInstanceOf(JobTokenExpiredException.class);
        }
    }

    @Test
    void aTimeClaimOutsideTheInstantRangeIsInvalidNotAnUnhandledError() {
        final String[] parts = codec.sign(claims).split("\\.");
        final String payload = new String(Base64.getUrlDecoder().decode(parts[1]), StandardCharsets.UTF_8);
        final String exp = "\"exp\":" + claims.expiresAt().getEpochSecond();
        final String nbf = "\"nbf\":" + NOW.getEpochSecond();
        for (final String tampered : new String[] {
            payload.replace(exp, "\"exp\":" + Long.MAX_VALUE),
            payload.replace(exp, "\"exp\":31556889864403200"),
            payload.replace(nbf, "\"nbf\":" + Long.MIN_VALUE)}) {
            assertThat(tampered).isNotEqualTo(payload);
            assertThatThrownBy(() -> codec.verify(resign(parts[0], encode(tampered))))
                    .isInstanceOf(InvalidJobTokenException.class)
                    .isNotInstanceOf(JobTokenExpiredException.class);
        }
    }

    private void assertInvalid(final String token) {
        assertThatThrownBy(() -> codec.verify(token)).isInstanceOf(InvalidJobTokenException.class);
    }

    private static String encode(final String json) {
        return B64.encodeToString(json.getBytes(StandardCharsets.UTF_8));
    }

    private static String headerWith(final String alg) {
        return encode("{\"alg\":\"" + alg + "\",\"typ\":\"sandbox-job+jwt\",\"kid\":\"k1\"}");
    }

    private static String resign(final String header, final String payload) {
        try {
            final Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(Base64.getDecoder().decode(KEY_A), "HmacSHA256"));
            final String signingInput = header + "." + payload;
            return signingInput + "." + B64.encodeToString(mac.doFinal(signingInput.getBytes(StandardCharsets.UTF_8)));
        } catch (java.security.GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }
}
