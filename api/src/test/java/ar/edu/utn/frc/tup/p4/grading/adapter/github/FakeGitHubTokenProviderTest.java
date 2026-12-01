package ar.edu.utn.frc.tup.p4.grading.adapter.github;

import java.util.List;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/** Behavior of the fake token provider used to test the coordinator. */
class FakeGitHubTokenProviderTest {

    private final FakeGitHubTokenProvider provider = new FakeGitHubTokenProvider();

    @Test
    void returnsTheConfiguredToken() {
        assertEquals("fake-token", provider.tokenFor("tpi-org/repo"));
        assertEquals("t", new FakeGitHubTokenProvider("t").tokenFor("tpi-org/repo"));
    }

    @Test
    void countsOneCallPerRun() {
        provider.tokenFor("tpi-org/alumno-123-ej4", "tpi-org/private-tests");
        provider.tokenFor("tpi-org/alumno-123-ej4", "tpi-org/private-tests");

        assertEquals(2, provider.tokensIssued());
    }

    @Test
    void recordsTheReposOfEachCallInOrder() {
        provider.tokenFor("tpi-org/alumno-123-ej4", "tpi-org/private-tests");
        provider.tokenFor("tpi-org/private-tests");

        assertEquals(List.of(
                List.of("tpi-org/alumno-123-ej4", "tpi-org/private-tests"),
                List.of("tpi-org/private-tests")), provider.requestedRepos());
    }

    @Test
    void rejectsNullRepos() {
        assertThrows(IllegalArgumentException.class, () -> provider.tokenFor((String[]) null));
    }

    @Test
    void rejectsEmptyRepos() {
        assertThrows(IllegalArgumentException.class, provider::tokenFor);
    }

    @Test
    void rejectsBlankRepo() {
        assertThrows(IllegalArgumentException.class, () -> provider.tokenFor("  "));
    }
}
