package ar.edu.utn.frc.tup.p4.grading.domain.target;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;

class CredentialRefTest {

    @Test
    void acceptsValidEnvReference() {
        final CredentialRef ref = CredentialRef.parse("env:GITHUB_ACTIONS_TOKEN");

        assertEquals("env", ref.scheme());
        assertEquals("GITHUB_ACTIONS_TOKEN", ref.name());
        assertEquals("env:GITHUB_ACTIONS_TOKEN", ref.toString());
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "ghp_abc123",
        "env:lower",
        "env:AB",
        "env:",
        "vault:GITHUB_ACTIONS_TOKEN",
        "env:1GITHUB_TOKEN"
    })
    void rejectsInvalidReferenceWithoutEchoingInput(final String invalidInput) {
        final IllegalArgumentException ex = assertThrows(
                IllegalArgumentException.class,
                () -> CredentialRef.parse(invalidInput));

        assertFalse(ex.getMessage().contains(invalidInput),
                "Exception message must never echo the invalid input");
    }

    @Test
    void rejectsNullReference() {
        assertThrows(IllegalArgumentException.class, () -> CredentialRef.parse(null));
    }

    @Test
    void constructorRejectsInvalidComponentsWithoutEchoingInput() {
        final String rawSecret = "ghp_secret_value_123";
        final IllegalArgumentException ex = assertThrows(
                IllegalArgumentException.class,
                () -> new CredentialRef("env", rawSecret));

        assertFalse(ex.getMessage().contains(rawSecret));
    }
}
