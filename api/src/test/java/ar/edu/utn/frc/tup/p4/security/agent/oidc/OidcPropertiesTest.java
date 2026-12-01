package ar.edu.utn.frc.tup.p4.security.agent.oidc;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class OidcPropertiesTest {

    private static final String DEFAULT_REPO_ID = "88888888";
    private static final String DEFAULT_OWNER_ID = "99999999";

    @Test
    @DisplayName("Instancia propiedades con valores válidos completos")
    void createsWithValidValues() {
        final OidcProperties properties = new OidcProperties(
                "https://token.actions.githubusercontent.com",
                "custom-audience",
                "custom-owner/custom-repo",
                "refs/heads/main",
                "custom-owner/custom-repo/.github/workflows/grade.yml@refs/heads/main",
                45L,
                "123456",
                "7890",
                "workflow_dispatch",
                "github-hosted"
        );

        assertThat(properties.issuer()).isEqualTo("https://token.actions.githubusercontent.com");
        assertThat(properties.expectedAudience()).isEqualTo("custom-audience");
        assertThat(properties.expectedRepository()).isEqualTo("custom-owner/custom-repo");
        assertThat(properties.expectedRef()).isEqualTo("refs/heads/main");
        assertThat(properties.expectedJobWorkflowRef())
                .isEqualTo("custom-owner/custom-repo/.github/workflows/grade.yml@refs/heads/main");
        assertThat(properties.clockSkewSeconds()).isEqualTo(45L);
        assertThat(properties.clockSkewDuration()).isEqualTo(Duration.ofSeconds(45));
        assertThat(properties.expectedRepositoryId()).isEqualTo("123456");
        assertThat(properties.expectedRepositoryOwnerId()).isEqualTo("7890");
        assertThat(properties.expectedEventName()).isEqualTo("workflow_dispatch");
        assertThat(properties.expectedRunnerEnvironment()).isEqualTo("github-hosted");
    }

    @Test
    @DisplayName("Permite propiedades opcionales eventName y runnerEnvironment nulas")
    void allowsNullOptionalProperties() {
        final OidcProperties properties = new OidcProperties(
                "https://token.actions.githubusercontent.com",
                "my-aud",
                "my-org/my-repo",
                "refs/heads/main",
                "my-org/my-repo/.github/workflows/grade.yml@refs/heads/main",
                30L,
                DEFAULT_REPO_ID,
                DEFAULT_OWNER_ID,
                null,
                null
        );

        assertThat(properties.expectedRepositoryId()).isEqualTo(DEFAULT_REPO_ID);
        assertThat(properties.expectedRepositoryOwnerId()).isEqualTo(DEFAULT_OWNER_ID);
        assertThat(properties.expectedEventName()).isNull();
        assertThat(properties.expectedRunnerEnvironment()).isNull();
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"   ", "\t", "\n"})
    @DisplayName("Rechaza issuer nulo o en blanco")
    void rejectsInvalidIssuer(final String invalidIssuer) {
        assertThatThrownBy(() -> new OidcProperties(
                invalidIssuer,
                "my-aud",
                "my-org/my-repo",
                "refs/heads/main",
                "my-org/my-repo/.github/workflows/grade.yml@refs/heads/main",
                30L,
                DEFAULT_REPO_ID, DEFAULT_OWNER_ID, null, null
        )).isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("issuer must not be null or blank");
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"   ", "\t", "\n"})
    @DisplayName("Rechaza expectedAudience nulo o en blanco")
    void rejectsInvalidAudience(final String invalidAudience) {
        assertThatThrownBy(() -> new OidcProperties(
                "https://token.actions.githubusercontent.com",
                invalidAudience,
                "my-org/my-repo",
                "refs/heads/main",
                "my-org/my-repo/.github/workflows/grade.yml@refs/heads/main",
                30L,
                DEFAULT_REPO_ID, DEFAULT_OWNER_ID, null, null
        )).isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("expected-audience must not be null or blank");
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"   ", "\t", "\n"})
    @DisplayName("Rechaza expectedRepository nulo o en blanco")
    void rejectsInvalidRepository(final String invalidRepo) {
        assertThatThrownBy(() -> new OidcProperties(
                "https://token.actions.githubusercontent.com",
                "my-aud",
                invalidRepo,
                "refs/heads/main",
                "my-org/my-repo/.github/workflows/grade.yml@refs/heads/main",
                30L,
                DEFAULT_REPO_ID, DEFAULT_OWNER_ID, null, null
        )).isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("expected-repository must not be null or blank");
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"   ", "\t", "\n"})
    @DisplayName("Rechaza expectedRef nulo o en blanco")
    void rejectsInvalidRef(final String invalidRef) {
        assertThatThrownBy(() -> new OidcProperties(
                "https://token.actions.githubusercontent.com",
                "my-aud",
                "my-org/my-repo",
                invalidRef,
                "my-org/my-repo/.github/workflows/grade.yml@refs/heads/main",
                30L,
                DEFAULT_REPO_ID, DEFAULT_OWNER_ID, null, null
        )).isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("expected-ref must not be null or blank");
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"   ", "\t", "\n"})
    @DisplayName("Rechaza expectedJobWorkflowRef nulo o en blanco")
    void rejectsInvalidJobWorkflowRef(final String invalidWorkflowRef) {
        assertThatThrownBy(() -> new OidcProperties(
                "https://token.actions.githubusercontent.com",
                "my-aud",
                "my-org/my-repo",
                "refs/heads/main",
                invalidWorkflowRef,
                30L,
                DEFAULT_REPO_ID, DEFAULT_OWNER_ID, null, null
        )).isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("expected-job-workflow-ref must not be null or blank");
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"   ", "\t", "\n"})
    @DisplayName("Rechaza expectedRepositoryId nulo o en blanco")
    void rejectsInvalidRepositoryId(final String invalidRepoId) {
        assertThatThrownBy(() -> new OidcProperties(
                "https://token.actions.githubusercontent.com",
                "my-aud",
                "my-org/my-repo",
                "refs/heads/main",
                "my-org/my-repo/.github/workflows/grade.yml@refs/heads/main",
                30L,
                invalidRepoId, DEFAULT_OWNER_ID, null, null
        )).isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("expected-repository-id must not be null or blank");
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"   ", "\t", "\n"})
    @DisplayName("Rechaza expectedRepositoryOwnerId nulo o en blanco")
    void rejectsInvalidRepositoryOwnerId(final String invalidOwnerId) {
        assertThatThrownBy(() -> new OidcProperties(
                "https://token.actions.githubusercontent.com",
                "my-aud",
                "my-org/my-repo",
                "refs/heads/main",
                "my-org/my-repo/.github/workflows/grade.yml@refs/heads/main",
                30L,
                DEFAULT_REPO_ID, invalidOwnerId, null, null
        )).isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("expected-repository-owner-id must not be null or blank");
    }

    @Test
    @DisplayName("Rechaza clockSkewSeconds negativo")
    void rejectsNegativeClockSkew() {
        assertThatThrownBy(() -> new OidcProperties(
                "https://token.actions.githubusercontent.com",
                "my-aud",
                "my-org/my-repo",
                "refs/heads/main",
                "my-org/my-repo/.github/workflows/grade.yml@refs/heads/main",
                -1L,
                DEFAULT_REPO_ID, DEFAULT_OWNER_ID, null, null
        )).isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("clock-skew-seconds must be non-negative");
    }
}
