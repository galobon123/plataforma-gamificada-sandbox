package ar.edu.utn.frc.tup.p4.grading.adapter.jenkins;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import org.junit.jupiter.api.Test;

class JenkinsTargetPropertiesTest {

    @Test
    void byDefaultOnlyTheHostOfTheConfiguredBaseUrlIsAllowed() {
        assertThat(new JenkinsTargetProperties("https://ci.example.org:8443/jenkins", null, false).rules()
                .validate("https://ci.example.org", "grade", "-", "env:JENKINS_TOKEN")).isEmpty();
        assertThat(new JenkinsTargetProperties("https://ci.example.org", List.of(), false).rules()
                .validate("https://other.example.org", "grade", "-", "env:JENKINS_TOKEN")).hasSize(1);
    }

    @Test
    void anExplicitListReplacesTheDefault() {
        final JenkinsTargetProperties props = new JenkinsTargetProperties("https://ci.example.org",
                List.of("a.example.org"), false);

        assertThat(props.rules().validate("https://a.example.org", "grade", "-", "env:JENKINS_TOKEN")).isEmpty();
        assertThat(props.rules().validate("https://ci.example.org", "grade", "-", "env:JENKINS_TOKEN")).hasSize(1);
    }

    @Test
    void anUnparseableBaseUrlNamesTheProperty() {
        final JenkinsTargetProperties props = new JenkinsTargetProperties("https://ci example.org", null, false);

        assertThatThrownBy(props::rules).isInstanceOf(IllegalArgumentException.class)
                .hasMessageStartingWith("app.jenkins.base-url");
    }

    @Test
    void withoutAnyHostNothingIsAllowedAndInsecureHttpFollowsTheFlag() {
        assertThat(new JenkinsTargetProperties("", null, false).rules()
                .validate("https://ci.example.org", "grade", "-", "env:JENKINS_TOKEN")).hasSize(1);
        assertThat(new JenkinsTargetProperties("http://ci.example.org", null, true).rules()
                .validate("http://ci.example.org", "grade", "-", "env:JENKINS_TOKEN")).isEmpty();
    }
}
