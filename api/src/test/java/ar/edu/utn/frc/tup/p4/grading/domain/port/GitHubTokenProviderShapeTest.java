package ar.edu.utn.frc.tup.p4.grading.domain.port;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** Pins the signature of the port; behavior is covered by the adapters. */
class GitHubTokenProviderShapeTest {

    private final GitHubTokenProvider provider = new StubProvider();

    @Test
    void tokenForTakesTheReposOfTheRunAndReturnsAToken() {
        assertEquals("token",
                provider.tokenFor("tpi-org/alumno-123-ej4", "tpi-org/private-tests"));
    }

    private static final class StubProvider implements GitHubTokenProvider {

        @Override
        public String tokenFor(final String... repos) {
            return "token";
        }
    }
}
