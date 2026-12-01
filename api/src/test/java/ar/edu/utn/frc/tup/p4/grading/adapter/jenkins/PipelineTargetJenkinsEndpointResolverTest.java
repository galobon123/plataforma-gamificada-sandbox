package ar.edu.utn.frc.tup.p4.grading.adapter.jenkins;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.p4.grading.domain.port.CredentialResolver;
import ar.edu.utn.frc.tup.p4.grading.domain.JenkinsEndpoint;
import ar.edu.utn.frc.tup.p4.grading.domain.port.JenkinsEndpointResolver;
import ar.edu.utn.frc.tup.p4.grading.domain.port.PermanentDispatchException;
import ar.edu.utn.frc.tup.p4.grading.domain.port.PipelineTargets;
import ar.edu.utn.frc.tup.p4.grading.domain.target.CredentialUnavailableException;
import ar.edu.utn.frc.tup.p4.grading.domain.target.PipelineTarget;
import ar.edu.utn.frc.tup.p4.grading.domain.target.PipelineTargetKind;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class PipelineTargetJenkinsEndpointResolverTest {

    private static final String SECRET = "bot:s3cr3t-token";
    private static final JenkinsEndpoint BOOTSTRAP = new JenkinsEndpoint("https://boot.example.org", "grade", "b", "t");

    private final PipelineTargets targets = mock(PipelineTargets.class);
    private final CredentialResolver credentials = mock(CredentialResolver.class);
    private final JenkinsEndpointResolver fallback = mock(JenkinsEndpointResolver.class);
    private PipelineTargetJenkinsEndpointResolver resolver;

    @BeforeEach
    void setUp() {
        when(credentials.resolve("env:JENKINS_TOKEN")).thenReturn(SECRET);
        when(fallback.resolve(null)).thenReturn(BOOTSTRAP);
        resolver = new PipelineTargetJenkinsEndpointResolver(targets, credentials, fallback);
    }

    private static PipelineTarget jenkins(final long id, final String url, final boolean active) {
        return new PipelineTarget(id, "jenkins-" + id, PipelineTargetKind.JENKINS, "jenkins/jenkins", "folder/grade",
                "-", url, "env:JENKINS_TOKEN", null, null, active, false, null, null, null);
    }

    private static PipelineTarget actions() {
        return new PipelineTarget(1L, "gh", PipelineTargetKind.GITHUB_ACTIONS, "o/r", "grade.yml", "main", null,
                "env:GITHUB_ACTIONS_TOKEN", null, null, true, true, null, null, null);
    }

    @Test
    void usesTheOnlyActiveJenkinsDestinationWithItsCredential() {
        when(targets.findAll()).thenReturn(List.of(actions(), jenkins(2, "https://ci.example.org/", true)));

        assertThat(resolver.resolve(null)).isEqualTo(
                new JenkinsEndpoint("https://ci.example.org", "folder/grade", "bot", "s3cr3t-token"));
    }

    @Test
    void theTokenMayContainColons() {
        when(credentials.resolve("env:JENKINS_TOKEN")).thenReturn("bot:abc:def");
        when(targets.findAll()).thenReturn(List.of(jenkins(2, "https://ci.example.org", true)));

        assertThat(resolver.resolve(null).apiToken()).isEqualTo("abc:def");
    }

    @Test
    void anInactiveDestinationIsIgnored() {
        when(targets.findAll()).thenReturn(List.of(jenkins(2, "https://off.example.org", false),
                jenkins(3, "https://ci.example.org", true)));

        assertThat(resolver.resolve(null).baseUrl()).isEqualTo("https://ci.example.org");
    }

    @Test
    void thePipelineTargetWinsOverTheProperties() {
        when(targets.findAll()).thenReturn(List.of(jenkins(2, "https://ci.example.org", true)));

        assertThat(resolver.resolve(null)).isNotEqualTo(BOOTSTRAP);
    }

    @Test
    void withoutADestinationThePropertiesAreTheBootstrap() {
        when(targets.findAll()).thenReturn(List.of(actions(), jenkins(2, "https://off.example.org", false)));

        assertThat(resolver.resolve(null)).isEqualTo(BOOTSTRAP);
    }

    @Test
    void withoutADestinationNorPropertiesItIsAConfigurationError() {
        when(targets.findAll()).thenReturn(List.of(actions()));
        final var alone = new PipelineTargetJenkinsEndpointResolver(targets, credentials, null);

        assertThatThrownBy(() -> alone.resolve(null)).isInstanceOf(PermanentDispatchException.class)
                .hasMessageContaining("no active JENKINS pipeline target");
    }

    @Test
    void multipleActiveDestinationsUseTheDefaultOne() {
        when(targets.findAll()).thenReturn(List.of(
                jenkins(2, "https://a.example.org", true),
                new PipelineTarget(3L, "jenkins-default", PipelineTargetKind.JENKINS,
                        "jenkins/jenkins", "folder/grade", "-", "https://b.example.org",
                        "env:JENKINS_TOKEN", null, null, true, true, null, null, null)));

        assertThat(resolver.resolve(null)).isEqualTo(
                new JenkinsEndpoint("https://b.example.org", "folder/grade", "bot", "s3cr3t-token"));
    }

    @Test
    void severalActiveDestinationsWithoutADefaultUseTheLowestId() {
        when(targets.findAll()).thenReturn(List.of(jenkins(3, "https://b.example.org", true),
                jenkins(2, "https://a.example.org", true)));

        assertThat(resolver.resolve(null).baseUrl()).isEqualTo("https://a.example.org");
    }

    @Test
    void theDestinationArgumentIsUsedAsIsWithoutListingTheTargets() {
        final PipelineTarget given = jenkins(9, "https://given.example.org", true);

        final JenkinsEndpoint endpoint = resolver.resolveTarget(given);

        assertThat(endpoint).isEqualTo(new JenkinsEndpoint(
                "https://given.example.org", "folder/grade", "bot", "s3cr3t-token"));
        verify(targets, never()).findAll();
    }

    @Test
    void aBrokenCredentialFailsWithoutEchoingTheSecret() {
        when(targets.findAll()).thenReturn(List.of(jenkins(2, "https://ci.example.org", true)));
        when(credentials.resolve("env:JENKINS_TOKEN")).thenReturn("no-colon-secret");
        assertThatThrownBy(() -> resolver.resolve(null)).isInstanceOf(PermanentDispatchException.class)
                .hasMessageNotContaining("no-colon-secret");

        when(credentials.resolve("env:JENKINS_TOKEN")).thenThrow(new CredentialUnavailableException("JENKINS_TOKEN"));
        assertThatThrownBy(() -> resolver.resolve(null)).isInstanceOf(PermanentDispatchException.class);
    }

    @Test
    void aStoredUrlGetsTheCredentialOfItsDestinationEvenIfInactive() {
        when(targets.findAll()).thenReturn(List.of(jenkins(2, "https://old.example.org/", false),
                jenkins(3, "https://ci.example.org", true)));

        assertThat(resolver.resolveStored("https://old.example.org", "old/job"))
                .isEqualTo(new JenkinsEndpoint("https://old.example.org", "old/job", "bot", "s3cr3t-token"));
    }

    @Test
    void anUnknownStoredUrlFallsBackToTheProperties() {
        when(targets.findAll()).thenReturn(List.of());
        when(fallback.resolveStored("https://x.example.org", "j")).thenReturn(BOOTSTRAP);

        assertThat(resolver.resolveStored("https://x.example.org", "j")).isEqualTo(BOOTSTRAP);
    }
}
