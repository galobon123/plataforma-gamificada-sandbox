package ar.edu.utn.frc.tup.p4.executions.domain;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Unit tests for {@link ChallengeRef} (HU-9.4-T1).
 */
class ChallengeRefTest {

    private static final String REPO = "utn-frc/sandbox";
    private static final String PATH = "exercises/tp1";
    private static final String SHA = "abc1234567890abcdef1234567890abcdef1234";

    @Test
    @DisplayName("Creates challenge ref from valid repo and path (average case)")
    void createsChallengeRefFromValidValues() {
        final ChallengeRef ref = new ChallengeRef(REPO, PATH);

        assertThat(ref.testsRepo()).isEqualTo(REPO);
        assertThat(ref.testsPath()).isEqualTo(PATH);
        assertThat(ref.canonicalKey()).isEqualTo(REPO + ":" + PATH);
    }

    @Test
    @DisplayName("Creates challenge ref from GradingInputs")
    void createsChallengeRefFromGradingInputs() {
        final GradingInputs inputs = new GradingInputs(
                new RepoRef("src/repo", SHA),
                new RepoRef(REPO, SHA),
                PATH);

        final ChallengeRef ref = ChallengeRef.from(inputs);

        assertThat(ref.testsRepo()).isEqualTo(REPO);
        assertThat(ref.testsPath()).isEqualTo(PATH);
    }

    @Test
    @DisplayName("Normalizes tests repo to lowercase (case-insensitivity)")
    void normalizesTestsRepoToLowercase() {
        final ChallengeRef refMixed = new ChallengeRef("UTN-FRC/SandBox", PATH);
        final ChallengeRef refLower = new ChallengeRef("utn-frc/sandbox", PATH);
        final ChallengeRef refUpper = new ChallengeRef("UTN-FRC/SANDBOX", PATH);

        assertThat(refMixed.testsRepo()).isEqualTo("utn-frc/sandbox");
        assertThat(refMixed.canonicalKey()).isEqualTo("utn-frc/sandbox:" + PATH);

        assertThat(refMixed)
                .isEqualTo(refLower)
                .isEqualTo(refUpper);
        assertThat(refMixed.hashCode())
                .isEqualTo(refLower.hashCode())
                .isEqualTo(refUpper.hashCode());
        assertThat(refMixed.canonicalKey())
                .isEqualTo(refLower.canonicalKey())
                .isEqualTo(refUpper.canonicalKey());
    }

    @Test
    @DisplayName("Normalizes tests repo to lowercase when created from GradingInputs")
    void normalizesTestsRepoFromGradingInputs() {
        final GradingInputs inputs = new GradingInputs(
                new RepoRef("Src/Repo", SHA),
                new RepoRef("Owner/Challenge-Repo", SHA),
                PATH);

        final ChallengeRef ref = ChallengeRef.from(inputs);

        assertThat(ref.testsRepo()).isEqualTo("owner/challenge-repo");
        assertThat(ref.canonicalKey()).isEqualTo("owner/challenge-repo:" + PATH);
    }

    @Test
    @DisplayName("Rejects null or blank values (error cases)")
    void rejectsNullOrBlankValues() {
        assertThatThrownBy(() -> new ChallengeRef(null, PATH))
                .isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> new ChallengeRef(REPO, null))
                .isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> new ChallengeRef("   ", PATH))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("testsRepo must not be blank");
        assertThatThrownBy(() -> new ChallengeRef(REPO, "   "))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("testsPath must not be blank");
        assertThatThrownBy(() -> ChallengeRef.from(null))
                .isInstanceOf(NullPointerException.class);
    }
}
