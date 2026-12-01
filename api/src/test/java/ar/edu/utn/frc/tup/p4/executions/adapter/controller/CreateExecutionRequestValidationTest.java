package ar.edu.utn.frc.tup.p4.executions.adapter.controller;

import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import jakarta.validation.ValidatorFactory;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.Set;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Direct Bean Validation constraint tests for {@link CreateExecutionRequest},
 * {@link CreateExecutionRequest.SourceRequest}, and {@link CreateExecutionRequest.TestsRequest}.
 *
 * <p>Validates all {@code @NotBlank}, {@code @NotNull}, {@code @Size}, and {@code @Pattern}
 * boundaries including edge cases, minimum/maximum lengths, and character set constraints.</p>
 */
class CreateExecutionRequestValidationTest {

    private static final String VALID_PROFILE = "java21-junit";
    private static final String VALID_STUDENT = "student-123";
    private static final String VALID_COURSE = "course-456";
    private static final String VALID_ATTEMPT = "attempt-789";
    private static final String VALID_REPO = "org/my-challenge";
    private static final String VALID_SHA = "0123456789abcdef0123456789abcdef01234567";
    private static final String VALID_PATH = "exercises/tp1/grading.yml";
    private static final String VALID_REF = "exam-2026_01.part:1-A";

    private static Validator validator;

    @BeforeAll
    static void setUpValidator() {
        try (ValidatorFactory factory = Validation.buildDefaultValidatorFactory()) {
            validator = factory.getValidator();
        }
    }

    private static CreateExecutionRequest.SourceRequest validSource() {
        return new CreateExecutionRequest.SourceRequest(VALID_REPO, VALID_SHA);
    }

    private static CreateExecutionRequest.TestsRequest validTests() {
        return new CreateExecutionRequest.TestsRequest(VALID_REPO, VALID_SHA, VALID_PATH);
    }

    private static CreateExecutionRequest validRequest() {
        return new CreateExecutionRequest(
                VALID_PROFILE,
                VALID_STUDENT,
                VALID_COURSE,
                VALID_ATTEMPT,
                validSource(),
                validTests(),
                VALID_REF
        );
    }

    @Test
    @DisplayName("Valid CreateExecutionRequest with null evaluationRef produces no violations")
    void validRequestWithNullEvaluationRefHasNoViolations() {
        final CreateExecutionRequest request = new CreateExecutionRequest(
                VALID_PROFILE,
                VALID_STUDENT,
                VALID_COURSE,
                VALID_ATTEMPT,
                validSource(),
                validTests(),
                null
        );
        final Set<ConstraintViolation<CreateExecutionRequest>> violations = validator.validate(request);
        assertThat(violations).isEmpty();
    }

    @ParameterizedTest(name = "{0} accepts {1} chars and rejects {2}")
    @CsvSource({
            "profileId, 50, 51",
            "studentId, 50, 51",
            "courseId, 50, 51",
            "attemptId, 100, 101",
            "evaluationRef, 100, 101"
    })
    @DisplayName("Id fields enforce their maximum length")
    void idFieldsEnforceMaxLength(final String field, final int max, final int overMax) {
        assertThat(violatedFields(withField(field, "a".repeat(max)))).doesNotContain(field);
        assertThat(violatedFields(withField(field, "a".repeat(overMax)))).contains(field);
    }

    private static CreateExecutionRequest withField(final String field, final String value) {
        return new CreateExecutionRequest(
                "profileId".equals(field) ? value : VALID_PROFILE,
                "studentId".equals(field) ? value : VALID_STUDENT,
                "courseId".equals(field) ? value : VALID_COURSE,
                "attemptId".equals(field) ? value : VALID_ATTEMPT,
                validSource(),
                validTests(),
                "evaluationRef".equals(field) ? value : VALID_REF);
    }

    private static Set<String> violatedFields(final CreateExecutionRequest request) {
        return validator.validate(request).stream()
                .map(v -> v.getPropertyPath().toString())
                .collect(Collectors.toSet());
    }

    @Nested
    @DisplayName("source nested validations")
    class SourceTests {

        @ParameterizedTest
        @NullAndEmptySource
        @ValueSource(strings = {"   ", "noslash", "too/many/slashes/here", "/leading-slash", "trailing-slash/"})
        @DisplayName("Rejects invalid repo in source")
        void rejectsInvalidSourceRepo(final String repo) {
            final CreateExecutionRequest.SourceRequest source = new CreateExecutionRequest.SourceRequest(repo, VALID_SHA);
            final Set<ConstraintViolation<CreateExecutionRequest.SourceRequest>> violations = validator.validate(source);
            assertThat(violations).anyMatch(v -> v.getPropertyPath().toString().equals("repo"));
        }

        @Test
        @DisplayName("Source repo accepts 200 chars and rejects 201")
        void enforcesMaxLengthOfSourceRepo() {
            final String atLimit = "a".repeat(99) + "/" + "b".repeat(100);
            final String overLimit = "a".repeat(100) + "/" + "b".repeat(100);
            assertThat(validator.validate(new CreateExecutionRequest.SourceRequest(atLimit, VALID_SHA))).isEmpty();
            assertThat(validator.validate(new CreateExecutionRequest.SourceRequest(overLimit, VALID_SHA)))
                    .anyMatch(v -> v.getPropertyPath().toString().equals("repo"));
        }

        @ParameterizedTest
        @NullAndEmptySource
        @ValueSource(strings = {
                "   ",
                "0123456789abcdef0123456789abcdef0123456",     // 39 chars (short)
                "0123456789abcdef0123456789abcdef012345678",    // 41 chars (long)
                "0123456789ABCDEF0123456789abcdef01234567",     // uppercase letters
                "0123456789ghijkl0123456789abcdef01234567",     // non-hex characters
                "0123456789abcdef 123456789abcdef01234567"      // space inside
        })
        @DisplayName("Rejects invalid sha in source")
        void rejectsInvalidSourceSha(final String sha) {
            final CreateExecutionRequest.SourceRequest source = new CreateExecutionRequest.SourceRequest(VALID_REPO, sha);
            final Set<ConstraintViolation<CreateExecutionRequest.SourceRequest>> violations = validator.validate(source);
            assertThat(violations).anyMatch(v -> v.getPropertyPath().toString().equals("sha"));
        }

        @Test
        @DisplayName("Cascades validation violations from source to parent request")
        void cascadesViolationsFromSource() {
            final CreateExecutionRequest.SourceRequest invalidSource = new CreateExecutionRequest.SourceRequest("bad-repo", "invalid-sha");
            final CreateExecutionRequest request = new CreateExecutionRequest(
                    VALID_PROFILE, VALID_STUDENT, VALID_COURSE, VALID_ATTEMPT, invalidSource, validTests(), VALID_REF);
            final Set<ConstraintViolation<CreateExecutionRequest>> violations = validator.validate(request);
            assertThat(violations).anyMatch(v -> v.getPropertyPath().toString().startsWith("source."));
        }
    }

    @Nested
    @DisplayName("tests nested validations")
    class TestsValidationTests {

        @Test
        @DisplayName("Cascades validation violations from tests to parent request")
        void cascadesViolationsFromTests() {
            final CreateExecutionRequest.TestsRequest invalidTests = new CreateExecutionRequest.TestsRequest(
                    "bad-repo", "invalid-sha", "/absolute/path");
            final CreateExecutionRequest request = new CreateExecutionRequest(
                    VALID_PROFILE, VALID_STUDENT, VALID_COURSE, VALID_ATTEMPT, validSource(), invalidTests, VALID_REF);
            final Set<ConstraintViolation<CreateExecutionRequest>> violations = validator.validate(request);
            assertThat(violations).anyMatch(v -> v.getPropertyPath().toString().startsWith("tests."));
        }
    }
}
