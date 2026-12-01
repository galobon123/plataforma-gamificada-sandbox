package ar.edu.utn.frc.tup.p4.grading.adapter;

import ar.edu.utn.frc.tup.p4.grading.adapter.controller.ResultBodyReader;
import ar.edu.utn.frc.tup.p4.grading.adapter.github.GitHubProperties;
import ar.edu.utn.frc.tup.p4.grading.domain.config.GradingConfigParser;
import ar.edu.utn.frc.tup.p4.grading.domain.manifest.ManifestLimits;
import ar.edu.utn.frc.tup.p4.grading.domain.port.GradingManifestSource;
import ar.edu.utn.frc.tup.p4.grading.domain.port.GradingProfileCatalog;
import ar.edu.utn.frc.tup.p4.grading.domain.composition.CompositionPlanSource;
import ar.edu.utn.frc.tup.p4.grading.usecase.BuildGradingManifest;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Wires the manifest use case (HU-3.1-T3, issue #275). The global limits are
 * validated here, at startup, so a manifest can never carry an out-of-range value.
 */
@Configuration
@EnableConfigurationProperties(GradingManifestProperties.class)
public class GradingManifestConfiguration {

    /** Default tarball size limit in bytes (10 MiB, matching GitHubProperties default). */
    public static final long DEFAULT_MAX_TARBALL_BYTES = 10_485_760L;

    /**
     * @param source reads the job
     * @param parser parses the stored grading.yml
     * @param catalog reads the grading profile catalog
     * @param properties the manifest properties
     * @param gitHubProperties optional GitHub properties when available
     * @param configuredMaxTarballBytes fallback configured value for {@code app.github.max-tarball-bytes}
     * @param planSource finds the composition plan of a job from its persisted inputs
     * @param perComponentEnabled whether per-component compositions build a schema_version 3 manifest (#725)
     * @param maxGradedComponents maximum graded components allowed per job (#725)
     * @return the use case that builds the manifest of a job
     */
    @Bean
    public BuildGradingManifest buildGradingManifest(final GradingManifestSource source,
                                                     final GradingConfigParser parser,
                                                     final GradingProfileCatalog catalog,
                                                     final GradingManifestProperties properties,
                                                     @Autowired(required = false) final GitHubProperties gitHubProperties,
                                                     @Value("${app.github.max-tarball-bytes:10485760}")
                                                     final long configuredMaxTarballBytes,
                                                     final CompositionPlanSource planSource,
                                                     @Value("${sandbox.composition.per-component.enabled:false}")
                                                     final boolean perComponentEnabled,
                                                     @Value("${sandbox.composition.max-graded-components:4}")
                                                     final int maxGradedComponents) {
        final long maxTarballBytes = gitHubProperties != null
                ? gitHubProperties.maxTarballBytes()
                : configuredMaxTarballBytes;
        if (maxTarballBytes <= 0) {
            throw new IllegalArgumentException("app.github.max-tarball-bytes must be positive, got "
                    + maxTarballBytes);
        }
        if (maxTarballBytes > ManifestLimits.MAX_TARBALL_BYTES) {
            throw new IllegalArgumentException("app.github.max-tarball-bytes must be at most "
                    + ManifestLimits.MAX_TARBALL_BYTES + ", got " + maxTarballBytes);
        }
        return new BuildGradingManifest(source, parser, catalog, new JacksonManifestWireSize(),
                properties.maxResultBytes(), maxTarballBytes, planSource)
                .withPerComponentGrading(perComponentEnabled, maxGradedComponents);
    }

    /**
     * @param properties the manifest properties
     * @return the reader of the result body, capped at {@code app.grading.max-result-bytes}
     */
    @Bean
    public ResultBodyReader resultBodyReader(final GradingManifestProperties properties) {
        return new ResultBodyReader(properties.maxResultBytes());
    }
}
