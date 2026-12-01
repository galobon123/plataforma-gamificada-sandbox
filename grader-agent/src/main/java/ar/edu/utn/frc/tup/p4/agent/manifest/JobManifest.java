package ar.edu.utn.frc.tup.p4.agent.manifest;

import ar.edu.utn.frc.tup.p4.runner.suites.SuitesJsonWriter;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * What the server asks the agent to run, already validated.
 *
 * @param jobId   the grading job, safe to put in a URL path
 * @param runner  the runner container and its limits, null for a schema-version 3 manifest
 * @param paths   where to download and post, relative to the API
 * @param grading the overlay and the suites
 * @param composition the components of a schema-version 2 manifest, null for version 1 and 3
 * @param components components of a schema_version 3 manifest, null otherwise; mutually exclusive with composition
 * @param componentSuites suite id to component id of a schema_version 3 manifest; empty for version 1 and 2,
 *                        where {@link #suiteComponents()} reads it from {@code composition} instead
 */
@SuppressWarnings("PMD.UnusedAssignment")
public record JobManifest(String jobId, ManifestRunner runner, ManifestPaths paths, ManifestGrading grading,
                          ManifestComposition composition, List<ManifestComponentSpec> components,
                          Map<String, String> componentSuites) {

    /**
     * A schema-version 2 manifest, or version 1 when composition is null.
     *
     * @param job        the grading job
     * @param container  the runner container and its limits
     * @param routes     where to download and post
     * @param evaluation the overlay and the suites
     * @param v2         the components of a schema-version 2 manifest, null for version 1
     */
    public JobManifest(String job, ManifestRunner container, ManifestPaths routes, ManifestGrading evaluation,
                       ManifestComposition v2) {
        this(job, container, routes, evaluation, v2, null, Map.of());
    }

    /**
     * A schema-version 1 manifest: no composition.
     *
     * @param job        the grading job
     * @param container  the runner container and its limits
     * @param routes     where to download and post
     * @param evaluation the overlay and the suites
     */
    public JobManifest(String job, ManifestRunner container, ManifestPaths routes, ManifestGrading evaluation) {
        this(job, container, routes, evaluation, null);
    }

    /** Rejects a missing part or an invalid combination of runner and components. */
    public JobManifest {
        Objects.requireNonNull(jobId, "jobId");
        Objects.requireNonNull(paths, "paths");
        Objects.requireNonNull(grading, "grading");
        componentSuites = componentSuites == null ? Map.of() : Map.copyOf(componentSuites);
        if (components == null) {
            Objects.requireNonNull(runner, "runner");
        } else {
            if (runner != null) {
                throw new IllegalArgumentException("schema_version 3 manifests must not carry a root runner");
            }
            if (composition != null) {
                throw new IllegalArgumentException("composition and components are mutually exclusive");
            }
            components = List.copyOf(components);
        }
    }

    /**
     * The component of each suite the result must report, empty for a version 1 manifest.
     *
     * @return suite id to component id
     */
    public Map<String, String> suiteComponents() {
        return composition != null ? composition.suiteComponents() : componentSuites;
    }

    /**
     * The folder of the student's repository a schema-version 2 job is built from.
     *
     * @return the source root, empty for the repository root and for version 1 and 3 manifests
     */
    public Optional<String> sourceRoot() {
        return composition == null ? Optional.empty() : Optional.ofNullable(composition.sourceRoot());
    }

    /**
     * Renders the suites as the {@code suites.json} the runner reads.
     *
     * @return the bytes of the file
     */
    public byte[] suitesJson() {
        return SuitesJsonWriter.render(Objects.requireNonNull(grading.suites(), "a Vitest job has no runner suites"));
    }
}
