package ar.edu.utn.frc.tup.p4.grading.domain;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.p4.grading.domain.target.FieldError;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

class JenkinsTargetRulesTest {

    private static final String URL = "https://ci.example.org";
    private static final String JOB = "folder/grade";
    private static final String REF = "env:JENKINS_TOKEN";

    private final JenkinsTargetRules rules = new JenkinsTargetRules(Set.of("ci.example.org"), false);

    private static List<String> codes(final List<FieldError> errors) {
        return errors.stream().map(FieldError::code).toList();
    }

    @Test
    void validTargetHasNoErrors() {
        assertThat(rules.validate(URL, JOB, "-", REF)).isEmpty();
        assertThat(rules.validate("https://CI.example.org:8443/jenkins/", JOB, "-", REF)).isEmpty();
    }

    @Test
    void rejectsNonHttpsUrlUnlessInsecureIsAllowed() {
        final List<FieldError> errors = rules.validate("http://ci.example.org", JOB, "-", REF);
        assertThat(errors).containsExactly(new FieldError("base_url", "JENKINS_URL_INVALID"));
        final JenkinsTargetRules insecure = new JenkinsTargetRules(Set.of("ci.example.org"), true);
        assertThat(insecure.validate("http://ci.example.org", JOB, "-", REF)).isEmpty();
    }

    @Test
    void rejectsMalformedUrls() {
        for (final String bad : new String[] {null, "", "ci.example.org", "https://", "ftp://ci.example.org",
            "https://ci.example.org?x=1", "https://ci.example.org#f", "https://user:pw@ci.example.org"}) {
            assertThat(codes(rules.validate(bad, JOB, "-", REF))).as(String.valueOf(bad))
                    .containsExactly("JENKINS_URL_INVALID");
        }
    }

    @Test
    void rejectsHostOutsideTheAllowedList() {
        assertThat(rules.validate("https://evil.example.com", JOB, "-", REF))
                .containsExactly(new FieldError("base_url", "JENKINS_HOST_NOT_ALLOWED"));
        assertThat(new JenkinsTargetRules(Set.of(), false).validate(URL, JOB, "-", REF))
                .extracting(FieldError::code).containsExactly("JENKINS_HOST_NOT_ALLOWED");
    }

    @Test
    void nullAllowedHostsDefaultsToEmpty() {
        final JenkinsTargetRules nullHostsRules = new JenkinsTargetRules(null, false);
        assertThat(nullHostsRules.validate(URL, JOB, "-", REF))
                .extracting(FieldError::code).containsExactly("JENKINS_HOST_NOT_ALLOWED");
    }

    @Test
    void rejectsInvalidJobNames() {
        final String tooLong = "a".repeat(61);
        for (final String bad : new String[] {null, "", "a/../b", "..", ".", "a//b", "a b", "/a", tooLong}) {
            assertThat(rules.validate(URL, bad, "-", REF)).as(String.valueOf(bad))
                    .containsExactly(new FieldError("workflow", "JENKINS_JOB_INVALID"));
        }
        assertThat(rules.validate(URL, "a".repeat(60), "-", REF)).isEmpty();
    }

    @Test
    void requiresTheCredentialReference() {
        for (final String bad : new String[] {null, "", "  "}) {
            assertThat(rules.validate(URL, JOB, "-", bad))
                    .containsExactly(new FieldError("credential_ref", "CREDENTIAL_REF_REQUIRED"));
        }
    }

    @Test
    void reportsEveryProblemAtOnce() {
        assertThat(codes(rules.validate("http://evil.example.com", "..", "-", null)))
                .containsExactly("JENKINS_URL_INVALID", "JENKINS_JOB_INVALID", "CREDENTIAL_REF_REQUIRED");
    }
}
