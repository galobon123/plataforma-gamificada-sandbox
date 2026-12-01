package ar.edu.utn.frc.tup.p4.grading.adapter.controller.profile;

import ar.edu.utn.frc.tup.p4.grading.domain.profile.CardSelector;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import java.util.Objects;

/**
 * Wire request for a card selector (HU-8.2-T1).
 *
 * @param field field name
 * @param label display label
 * @param format validation rule format
 * @param min minimum elements
 * @param max maximum elements
 */
public record CardSelectorRequest(
        @NotBlank String field,
        @NotBlank String label,
        @NotBlank String format,
        @NotNull Integer min,
        @NotNull Integer max) {

    /**
     * Converts to domain {@link CardSelector}.
     *
     * @return domain card selector
     */
    public CardSelector toDomain() {
        return new CardSelector(field, label, format, Objects.requireNonNull(min, "min"),
                Objects.requireNonNull(max, "max"));
    }
}
