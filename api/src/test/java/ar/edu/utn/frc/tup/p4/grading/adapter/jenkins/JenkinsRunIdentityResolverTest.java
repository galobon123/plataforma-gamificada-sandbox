package ar.edu.utn.frc.tup.p4.grading.adapter.jenkins;

import ar.edu.utn.frc.tup.p4.grading.adapter.jenkins.JenkinsDispatchRepository.Dispatch;
import org.junit.jupiter.api.Test;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class JenkinsRunIdentityResolverTest {

    private static final String BASE = "https://jenkins.example";

    private final JenkinsDispatchRepository repository = mock(JenkinsDispatchRepository.class);
    private final JenkinsRunIdentityResolver resolver = new JenkinsRunIdentityResolver(repository);

    @Test
    void aStoredBuildNumberIsTheRunIdentity() {
        when(repository.find(5L)).thenReturn(Optional.of(new Dispatch(BASE, "grade", 77L, 7)));

        assertThat(resolver.runIdFor(5L)).contains("jenkins:grade#7");
    }

    @Test
    void withoutABuildNumberThereIsNoIdentity() {
        when(repository.find(5L)).thenReturn(Optional.of(new Dispatch(BASE, "grade", 77L, null)));

        assertThat(resolver.runIdFor(5L)).isEmpty();
    }

    @Test
    void withoutADispatchThereIsNoIdentity() {
        when(repository.find(5L)).thenReturn(Optional.empty());

        assertThat(resolver.runIdFor(5L)).isEmpty();
    }

    @Test
    void theLongestIdentityFitsInOneHundredCharacters() {
        final String longestJob = "a".repeat(29) + "/" + "b".repeat(30);
        when(repository.find(5L)).thenReturn(Optional.of(new Dispatch(BASE, "x".repeat(60), 1L, Integer.MAX_VALUE)));
        when(repository.find(6L)).thenReturn(Optional.of(new Dispatch(BASE, longestJob, 1L, Integer.MAX_VALUE)));

        assertThat(resolver.runIdFor(5L).orElseThrow()).hasSizeLessThanOrEqualTo(100)
                .isEqualTo("jenkins:" + "x".repeat(60) + "#" + Integer.MAX_VALUE);
        assertThat(resolver.runIdFor(6L).orElseThrow()).hasSizeLessThanOrEqualTo(100);
    }
}
