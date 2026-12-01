package ar.edu.utn.frc.tup.p4.grading.adapter;

import ar.edu.utn.frc.tup.p4.grading.domain.manifest.ManifestLimits;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Global limits of the protocol-B manifest (HU-3.1-T3, spec §4, M6). Invalid
 * values stop the context.
 *
 * @param maxResultBytes {@code app.grading.max-result-bytes}, 4096..2097152 (D10b)
 */
@ConfigurationProperties(prefix = "app.grading")
public record GradingManifestProperties(
        @DefaultValue("1048576") int maxResultBytes) {

    /**
     * Validates {@code max-result-bytes}.
     */
    public GradingManifestProperties {
        if (maxResultBytes < ManifestLimits.MIN_RESULT_BYTES || maxResultBytes > ManifestLimits.MAX_RESULT_BYTES) {
            throw new IllegalArgumentException("app.grading.max-result-bytes must be within "
                    + ManifestLimits.MIN_RESULT_BYTES + ".." + ManifestLimits.MAX_RESULT_BYTES
                    + ", got " + maxResultBytes);
        }
    }
}
