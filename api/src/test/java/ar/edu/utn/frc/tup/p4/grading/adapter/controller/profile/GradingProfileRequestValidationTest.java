package ar.edu.utn.frc.tup.p4.grading.adapter.controller.profile;

import jakarta.validation.Validation;
import jakarta.validation.Validator;
import jakarta.validation.ValidatorFactory;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.math.BigDecimal;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Unit tests for Bean Validation constraints, formats, and boundaries on
 * {@link CreateGradingProfileRequest}, {@link UpdateGradingProfileRequest},
 * {@link CardTypeRequest}, and {@link CardSelectorRequest}.
 */
class GradingProfileRequestValidationTest {

    private static final String VALID_ID = "java21-junit";
    private static final String VALID_DISPLAY_NAME = "Java 21 with JUnit 5";
    private static final String VALID_IMAGE = "ghcr.io/org/runner@sha256:" + "a".repeat(64);
    private static final List<CardSelectorRequest> VALID_SELECTORS = List.of(
            new CardSelectorRequest("classes", "Clase", "java-binary-name", 1, 1));
    private static final List<CardTypeRequest> VALID_CARD_TYPES = List.of(
            new CardTypeRequest("class", "Clase", VALID_SELECTORS));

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

    private static CreateGradingProfileRequest createRequest(
            final String id, final String displayName, final String image, final String toolVersion) {
        return new CreateGradingProfileRequest(
                id, displayName, image, null,
                new BigDecimal("1.5"), 128, 30, 256, 60, 512,
                List.of(30, 60), List.of(256, 512), VALID_CARD_TYPES, true, toolVersion, null, null);
    }

    @ParameterizedTest
    @ValueSource(strings = {"-invalid-start", "Java21", "java_21", "java.21", "java 21", "java@junit"})
    @DisplayName("Create request rejects non-compliant id formats")
    void createRejectsNonCompliantIdFormat(final String invalidId) {
        final CreateGradingProfileRequest request = createRequest(invalidId, VALID_DISPLAY_NAME, VALID_IMAGE, null);
        assertThat(validator.validate(request))
                .anyMatch(v -> v.getPropertyPath().toString().equals("id"));
    }

    @Test
    @DisplayName("Create request rejects oversized id (>50 characters)")
    void createRejectsOversizedId() {
        final String oversizedId = "a".repeat(51);
        final CreateGradingProfileRequest request = createRequest(oversizedId, VALID_DISPLAY_NAME, VALID_IMAGE, null);
        assertThat(validator.validate(request))
                .anyMatch(v -> v.getPropertyPath().toString().equals("id"));
    }

    @Test
    @DisplayName("Create request rejects oversized display name (>100 characters)")
    void createRejectsOversizedDisplayName() {
        final String oversized = "a".repeat(101);
        final CreateGradingProfileRequest request = createRequest(VALID_ID, oversized, VALID_IMAGE, null);
        assertThat(validator.validate(request))
                .anyMatch(v -> v.getPropertyPath().toString().equals("displayName"));
    }

    @Test
    @DisplayName("Create request rejects oversized image (>300 characters)")
    void createRejectsOversizedImage() {
        final String oversized = "a".repeat(301);
        final CreateGradingProfileRequest request = createRequest(VALID_ID, VALID_DISPLAY_NAME, oversized, null);
        assertThat(validator.validate(request))
                .anyMatch(v -> v.getPropertyPath().toString().equals("image"));
    }

    @Test
    @DisplayName("Create request rejects blank-only tool_version while accepting null or non-blank")
    void createValidatesToolVersion() {
        final CreateGradingProfileRequest blankVersion = createRequest(VALID_ID, VALID_DISPLAY_NAME, VALID_IMAGE, "   ");
        assertThat(validator.validate(blankVersion))
                .anyMatch(v -> v.getPropertyPath().toString().equals("toolVersion"));

        final CreateGradingProfileRequest nullVersion = createRequest(VALID_ID, VALID_DISPLAY_NAME, VALID_IMAGE, null);
        assertThat(validator.validate(nullVersion)).isEmpty();

        final CreateGradingProfileRequest validVersion = createRequest(VALID_ID, VALID_DISPLAY_NAME, VALID_IMAGE, "1.0.0");
        assertThat(validator.validate(validVersion)).isEmpty();
    }

    @Test
    @DisplayName("Create request cascades validation to card_types and selectors")
    void createCascadesValidationToCardTypes() {
        final List<CardSelectorRequest> invalidSelectors = List.of(
                new CardSelectorRequest("", "Label", "format", 1, 1));
        final List<CardTypeRequest> invalidCardTypes = List.of(
                new CardTypeRequest("id", "label", invalidSelectors));

        final CreateGradingProfileRequest request = new CreateGradingProfileRequest(
                VALID_ID, VALID_DISPLAY_NAME, VALID_IMAGE, null,
                new BigDecimal("1.5"), 128, 30, 256, 60, 512,
                List.of(30, 60), List.of(256, 512), invalidCardTypes, true, null, null, null);

        assertThat(validator.validate(request))
                .anyMatch(v -> v.getPropertyPath().toString().contains("cardTypes"));
    }
}
