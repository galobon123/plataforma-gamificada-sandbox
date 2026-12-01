package ar.edu.utn.frc.tup.p4.grading.adapter.controller.profile;

import ar.edu.utn.frc.tup.p4.grading.domain.profile.CardSelector;
import ar.edu.utn.frc.tup.p4.grading.domain.profile.CardType;
import ar.edu.utn.frc.tup.p4.grading.domain.profile.GradingProfile;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.List;

/**
 * Wire response for a single grading profile (HU-8.1-T4).
 *
 * @param id profile identifier
 * @param displayName friendly display name
 * @param image runner image
 * @param desktopToolchainImage optional desktop toolchain image
 * @param cardTypes supported card types
 * @param limits resource limits
 */
public record GradingProfileResponse(
        String id,
        @JsonProperty("display_name") String displayName,
        String image,
        @JsonProperty("desktop_toolchain_image") String desktopToolchainImage,
        @JsonProperty("card_types") List<CardTypeResponse> cardTypes,
        LimitsResponse limits) {

    /**
     * Maps a domain profile to wire response.
     *
     * @param profile domain profile
     * @return wire response
     */
    public static GradingProfileResponse from(final GradingProfile profile) {
        return new GradingProfileResponse(
                profile.id(),
                profile.displayName(),
                profile.image(),
                profile.desktopToolchainImage(),
                profile.cardTypes().stream().map(CardTypeResponse::from).toList(),
                LimitsResponse.from(profile)
        );
    }

    /**
     * Wire response for card type.
     *
     * @param id card type identifier
     * @param label display label
     * @param selectors card selectors
     */
    public record CardTypeResponse(
            String id,
            String label,
            List<SelectorResponse> selectors) {

        /**
         * Maps domain card type to wire response.
         *
         * @param cardType domain card type
         * @return wire response
         */
        public static CardTypeResponse from(final CardType cardType) {
            return new CardTypeResponse(
                    cardType.id(),
                    cardType.label(),
                    cardType.selectors().stream().map(SelectorResponse::from).toList()
            );
        }
    }

    /**
     * Wire response for selector.
     *
     * @param field field name
     * @param label display label
     * @param format validation rule
     * @param min minimum items
     * @param max maximum items
     */
    public record SelectorResponse(
            String field,
            String label,
            String format,
            int min,
            int max) {

        /**
         * Maps domain card selector to wire response.
         *
         * @param selector domain card selector
         * @return wire response
         */
        public static SelectorResponse from(final CardSelector selector) {
            return new SelectorResponse(
                    selector.field(),
                    selector.label(),
                    selector.format(),
                    selector.min(),
                    selector.max()
            );
        }
    }

    /**
     * Wire response for profile limits.
     *
     * @param minTimeoutSec minimum timeout in seconds a grading.yml may ask for
     * @param defaultTimeoutSec default timeout in seconds
     * @param maxTimeoutSec maximum timeout in seconds
     * @param timeoutOptionsSec available timeout choices in seconds
     * @param minMemoryMb minimum memory in MB a grading.yml may ask for
     * @param defaultMemoryMb default memory in MB
     * @param maxMemoryMb maximum memory in MB
     * @param memoryOptionsMb available memory choices in MB
     */
    public record LimitsResponse(
            @JsonProperty("min_timeout_sec") int minTimeoutSec,
            @JsonProperty("default_timeout_sec") int defaultTimeoutSec,
            @JsonProperty("max_timeout_sec") int maxTimeoutSec,
            @JsonProperty("timeout_options_sec") List<Integer> timeoutOptionsSec,
            @JsonProperty("min_memory_mb") int minMemoryMb,
            @JsonProperty("default_memory_mb") int defaultMemoryMb,
            @JsonProperty("max_memory_mb") int maxMemoryMb,
            @JsonProperty("memory_options_mb") List<Integer> memoryOptionsMb) {

        /**
         * Maps domain profile limits to wire response.
         *
         * @param profile domain profile
         * @return wire response
         */
        public static LimitsResponse from(final GradingProfile profile) {
            return new LimitsResponse(
                    profile.minTimeoutSec(),
                    profile.defaultTimeoutSec(),
                    profile.maxTimeoutSec(),
                    profile.timeoutOptionsSec(),
                    profile.minMemoryMb(),
                    profile.defaultMemoryMb(),
                    profile.maxMemoryMb(),
                    profile.memoryOptionsMb()
            );
        }
    }
}
