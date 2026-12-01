package ar.edu.utn.frc.tup.p4.grading.adapter.controller.profile;

import ar.edu.utn.frc.tup.p4.grading.GradingProfileFixtures;
import ar.edu.utn.frc.tup.p4.grading.domain.profile.GradingProfile;
import java.math.BigDecimal;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * The request DTOs must not silently coerce a missing mandatory field into a
 * default ({@code 0}). Bean Validation keeps such a request out over HTTP, but
 * {@code toDomain()} is public and a direct caller can pass a null: that must
 * fail loudly instead of producing a payload nobody sent (issue #465, O4-006).
 */
class GradingProfileRequestMappingTest {

    private static final String IMAGE = "ghcr.io/org/runner@sha256:" + "a".repeat(64);
    private static final List<CardTypeRequest> CARD_TYPES =
            List.of(new CardTypeRequest("methods", "Metodos",
                    List.of(new CardSelectorRequest("classes", "Clases", "java-binary-name", 1, 1),
                            new CardSelectorRequest("methods", "Metodos", "java-identifier", 1, 10))));

    @Test
    @DisplayName("create maps every mandatory field verbatim, without defaults")
    void createMapsEveryMandatoryFieldVerbatim() {
        final CreateGradingProfileRequest request = new CreateGradingProfileRequest(
                "profile-x", "Profile X", IMAGE, null, new BigDecimal("2"),
                64, 30, 512, 60, 1024, List.of(30, 60), List.of(512, 1024), CARD_TYPES, true, "7.10.0", null, null);

        final var profile = request.toDomain();

        assertThat(profile.cpus()).isEqualByComparingTo(new BigDecimal("2"));
        assertThat(profile.pids()).isEqualTo(64);
        assertThat(profile.defaultTimeoutSec()).isEqualTo(30);
        assertThat(profile.defaultMemoryMb()).isEqualTo(512);
        assertThat(profile.maxTimeoutSec()).isEqualTo(60);
        assertThat(profile.maxMemoryMb()).isEqualTo(1024);
        assertThat(profile.cardTypes()).hasSize(1);
        assertThat(profile.toolVersion()).isEqualTo("7.10.0");
    }

    @Test
    @DisplayName("create fails loudly when a mandatory integer is null instead of defaulting it to 0")
    void createFailsLoudlyWhenAMandatoryIntegerIsNull() {
        final CreateGradingProfileRequest request = new CreateGradingProfileRequest(
                "profile-x", "Profile X", IMAGE, null, new BigDecimal("2"),
                null, 30, 512, 60, 1024, List.of(30, 60), List.of(512, 1024), CARD_TYPES, true, null, null, null);

        assertThatThrownBy(request::toDomain)
                .isInstanceOf(NullPointerException.class)
                .hasMessage("pids");
    }

    @Test
    @DisplayName("create fails loudly when cpus is null instead of defaulting it to 0")
    void createFailsLoudlyWhenCpusIsNull() {
        final CreateGradingProfileRequest request = new CreateGradingProfileRequest(
                "profile-x", "Profile X", IMAGE, null, null,
                64, 30, 512, 60, 1024, List.of(30, 60), List.of(512, 1024), CARD_TYPES, true, null, null, null);

        assertThatThrownBy(request::toDomain)
                .isInstanceOf(NullPointerException.class)
                .hasMessage("cpus");
    }

    @Test
    @DisplayName("create fails loudly when card types are null instead of mapping them to null")
    void createFailsLoudlyWhenCardTypesAreNull() {
        final CreateGradingProfileRequest request = new CreateGradingProfileRequest(
                "profile-x", "Profile X", IMAGE, null, new BigDecimal("2"),
                64, 30, 512, 60, 1024, List.of(30, 60), List.of(512, 1024), null, true, null, null, null);

        assertThatThrownBy(request::toDomain)
                .isInstanceOf(NullPointerException.class)
                .hasMessage("cardTypes");
    }

    @Test
    @DisplayName("update maps every mandatory field verbatim, without defaults")
    void updateMapsEveryMandatoryFieldVerbatim() {
        final UpdateGradingProfileRequest request = new UpdateGradingProfileRequest(
                "Profile X", IMAGE, null, new BigDecimal("2"),
                64, 30, 512, 60, 1024, List.of(30, 60), List.of(512, 1024), CARD_TYPES, null, null, null);

        final var profile = request.toDomain("profile-x", storedProfile());

        assertThat(profile.pids()).isEqualTo(64);
        assertThat(profile.maxMemoryMb()).isEqualTo(1024);
        assertThat(profile.cardTypes()).hasSize(1);
    }

    @Test
    @DisplayName("update fails loudly when a mandatory integer is null instead of defaulting it to 0")
    void updateFailsLoudlyWhenAMandatoryIntegerIsNull() {
        final UpdateGradingProfileRequest request = new UpdateGradingProfileRequest(
                "Profile X", IMAGE, null, new BigDecimal("2"),
                null, 30, 512, 60, 1024, List.of(30, 60), List.of(512, 1024), CARD_TYPES, null, null, null);

        assertThatThrownBy(() -> request.toDomain("profile-x", storedProfile()))
                .isInstanceOf(NullPointerException.class)
                .hasMessage("pids");
    }

    @Test
    @DisplayName("create carries the minimums of the request into the domain profile")
    void createCarriesTheMinimums() {
        final CreateGradingProfileRequest request = new CreateGradingProfileRequest(
                "profile-x", "Profile X", IMAGE, null, new BigDecimal("2"),
                64, 60, 512, 60, 1024, List.of(30, 60), List.of(320, 512, 1024), CARD_TYPES, true, null, 30, 320);

        final var profile = request.toDomain();

        assertThat(profile.minTimeoutSec()).isEqualTo(30);
        assertThat(profile.minMemoryMb()).isEqualTo(320);
    }

    @Test
    @DisplayName("create without minimums leaves the profile at the global floor")
    void createWithoutMinimumsUsesTheGlobalFloor() {
        final CreateGradingProfileRequest request = new CreateGradingProfileRequest(
                "profile-x", "Profile X", IMAGE, null, new BigDecimal("2"),
                64, 30, 512, 60, 1024, List.of(30, 60), List.of(512, 1024), CARD_TYPES, true, null, null, null);

        final var profile = request.toDomain();

        assertThat(profile.minTimeoutSec()).isEqualTo(GradingProfile.MIN_TIMEOUT_SEC);
        assertThat(profile.minMemoryMb()).isEqualTo(GradingProfile.MIN_MEMORY_MB);
    }

    @Test
    @DisplayName("update carries the minimums of the request into the domain profile")
    void updateCarriesTheMinimums() {
        final UpdateGradingProfileRequest request = new UpdateGradingProfileRequest(
                "Profile X", IMAGE, null, new BigDecimal("2"),
                64, 60, 512, 60, 1024, List.of(30, 60), List.of(320, 512, 1024), CARD_TYPES, null, 30, 320);

        final var profile = request.toDomain("profile-x", storedProfile());

        assertThat(profile.minTimeoutSec()).isEqualTo(30);
        assertThat(profile.minMemoryMb()).isEqualTo(320);
    }

    @Test
    @DisplayName("update without minimums keeps the minimums of the stored profile")
    void updateWithoutMinimumsKeepsTheStoredOnes() {
        final GradingProfile stored = new GradingProfile(
                "profile-x", "Profile X", true, IMAGE, null, null, new BigDecimal("2"),
                64, 30, 320, 60, 512, 60, 1024, List.of(30, 60), List.of(512, 1024),
                CARD_TYPES.stream().map(CardTypeRequest::toDomain).toList(), null);
        final UpdateGradingProfileRequest request = new UpdateGradingProfileRequest(
                "Profile X", IMAGE, null, new BigDecimal("2"),
                64, 60, 512, 60, 1024, List.of(30, 60), List.of(512, 1024), CARD_TYPES, null, null, null);

        final var profile = request.toDomain("profile-x", stored);

        assertThat(profile.minTimeoutSec()).isEqualTo(30);
        assertThat(profile.minMemoryMb()).isEqualTo(320);
    }

    @Test
    @DisplayName("update with minimums overrides the minimums of the stored profile")
    void updateWithMinimumsOverridesTheStoredOnes() {
        final GradingProfile stored = new GradingProfile(
                "profile-x", "Profile X", true, IMAGE, null, null, new BigDecimal("2"),
                64, 30, 320, 60, 512, 60, 1024, List.of(30, 60), List.of(512, 1024),
                CARD_TYPES.stream().map(CardTypeRequest::toDomain).toList(), null);
        final UpdateGradingProfileRequest request = new UpdateGradingProfileRequest(
                "Profile X", IMAGE, null, new BigDecimal("2"),
                64, 60, 512, 60, 1024, List.of(45, 60), List.of(384, 512, 1024), CARD_TYPES, null, 45, 384);

        final var profile = request.toDomain("profile-x", stored);

        assertThat(profile.minTimeoutSec()).isEqualTo(45);
        assertThat(profile.minMemoryMb()).isEqualTo(384);
    }

    private static GradingProfile storedProfile() {
        return GradingProfileFixtures.withoutMinimums(
                "profile-x", "Profile X", true, IMAGE, null, null, new BigDecimal("2"),
                64, 60, 512, 60, 1024, List.of(30, 60), List.of(512, 1024),
                CARD_TYPES.stream().map(CardTypeRequest::toDomain).toList(), null);
    }
}
