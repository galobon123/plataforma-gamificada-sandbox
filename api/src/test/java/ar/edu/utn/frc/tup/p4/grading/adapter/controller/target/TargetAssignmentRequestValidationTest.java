package ar.edu.utn.frc.tup.p4.grading.adapter.controller.target;

import jakarta.validation.Validation;
import jakarta.validation.Validator;
import jakarta.validation.ValidatorFactory;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Issue #477: {@code tests_repo} de la asignacion rechaza segmentos {@code .}
 * y {@code ..}, igual que {@code tests_path}.
 */
class TargetAssignmentRequestValidationTest {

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
    void rejectsDotSegmentsInTestsRepo(final String repo) {
        assertThat(validator.validate(new TargetAssignmentRequest(repo, "tests", 1L))).isNotEmpty();
    }

    @Test
    void acceptsOwnerRepo() {
        assertThat(validator.validate(new TargetAssignmentRequest("tpi-org/private-tests", "tests", 1L))).isEmpty();
    }
}
