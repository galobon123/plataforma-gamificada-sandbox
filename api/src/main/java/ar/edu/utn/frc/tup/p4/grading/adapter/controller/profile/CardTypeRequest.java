package ar.edu.utn.frc.tup.p4.grading.adapter.controller.profile;

import ar.edu.utn.frc.tup.p4.grading.domain.profile.CardSelector;
import ar.edu.utn.frc.tup.p4.grading.domain.profile.CardType;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

import java.util.List;
import java.util.Objects;

/**
 * Wire request for a card type (HU-8.2-T1).
 *
 * @param id card type identifier
 * @param label display label
 * @param selectors list of card selectors
 */
public record CardTypeRequest(
        @NotBlank String id,
        @NotBlank String label,
        @NotNull @Valid List<CardSelectorRequest> selectors) {

    /**
     * Converts to domain {@link CardType}.
     *
     * @return domain card type
     */
    public CardType toDomain() {
        final List<CardSelector> domainSelectors = Objects.requireNonNull(selectors, "selectors")
                .stream().map(CardSelectorRequest::toDomain).toList();
        return new CardType(id, label, domainSelectors);
    }
}
