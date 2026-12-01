package ar.edu.utn.frc.tup.p4.executions.adapter.controller;

import jakarta.validation.Validation;
import jakarta.validation.Validator;
import jakarta.validation.ValidatorFactory;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Issue #477: {@code source.repo} y {@code tests.repo} rechazan segmentos
 * {@code .} y {@code ..}, igual que {@code tests.path}, asi el repo no arma
 * URLs ni claves de limites con traversal.
 */
class RepoValidationTest {

    private static final String SHA = "a".repeat(40);

    private static ValidatorFactory factory;
    private static Validator validator;

    @BeforeAll
    static void setUpValidator() {
        factory = Validation.buildDefaultValidatorFactory();
        validator = factory.getValidator();
    }

    @AfterAll
    static void closeValidator() {
        factory.close();
    }

    @ParameterizedTest
    @ValueSource(strings = {"owner/..", "../repo", "owner/.", "./repo"})
    void rejectsDotSegments(final String repo) {
        assertThat(validator.validate(new CreateExecutionRequest.SourceRequest(repo, SHA))).isNotEmpty();
        assertThat(validator.validate(new CreateExecutionRequest.TestsRequest(repo, SHA, "tests"))).isNotEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"owner/repo", "my-org/my.repo", "owner/repo."})
    void acceptsOwnerRepo(final String repo) {
        assertThat(validator.validate(new CreateExecutionRequest.SourceRequest(repo, SHA))).isEmpty();
        assertThat(validator.validate(new CreateExecutionRequest.TestsRequest(repo, SHA, "tests"))).isEmpty();
    }
}
