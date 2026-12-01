package ar.edu.utn.frc.tup.p4.grading.adapter;

import ar.edu.utn.frc.tup.p4.grading.domain.manifest.GradingManifest;
import ar.edu.utn.frc.tup.p4.grading.domain.manifest.ManifestComponentSpec;
import ar.edu.utn.frc.tup.p4.grading.domain.manifest.ManifestComposition;
import ar.edu.utn.frc.tup.p4.grading.domain.manifest.ManifestLimits;
import ar.edu.utn.frc.tup.p4.grading.domain.manifest.ManifestMaterial;
import ar.edu.utn.frc.tup.p4.grading.domain.manifest.ManifestSuite;
import ar.edu.utn.frc.tup.p4.grading.domain.manifest.RunnerKind;
import ar.edu.utn.frc.tup.p4.grading.domain.manifest.RunnerSpec;
import ar.edu.utn.frc.tup.p4.grading.domain.port.ManifestWireSize;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Computes the JSON wire size of a manifest with Jackson and rejects the ones over the agent
 * cap ({@link GradingManifest#MAX_BYTES}) or the runner suites-file cap
 * ({@link GradingManifest#MAX_SUITES_BYTES}). It keeps the serializer out of the domain record.
 */
public final class JacksonManifestWireSize implements ManifestWireSize {

    /** Serializer used to compute wire size. */
    private final ObjectMapper json;

    /** Creates a sizer with a default serializer. */
    public JacksonManifestWireSize() {
        this(new ObjectMapper());
    }

    /**
     * @param mapper the serializer whose output length is measured
     */
    public JacksonManifestWireSize(final ObjectMapper mapper) {
        this.json = mapper;
    }

    @Override
    public void verify(final GradingManifest manifest) {
        final RunnerSpec runner = manifest.runner();
        final ManifestMaterial material = manifest.material();
        final List<ManifestSuite> suites = manifest.suites();
        final String jobId = manifest.jobId();
        final String result = manifest.result();
        final Map<String, Object> runnerMap;
        if (runner != null) {
            runnerMap = new LinkedHashMap<>();
            runnerMap.put("image", runner.image());
            final ManifestLimits limits = runner.limits();
            final Map<String, Object> limitsMap = new LinkedHashMap<>();
            limitsMap.put("cpus", limits.cpus());
            limitsMap.put("memory_mb", limits.memoryMb());
            limitsMap.put("pids", limits.pids());
            limitsMap.put("timeout_sec", limits.timeoutSec());
            limitsMap.put("max_result_bytes", limits.maxResultBytes());
            limitsMap.put("max_tarball_bytes", limits.maxTarballBytes());
            runnerMap.put("limits", limitsMap);
        } else {
            runnerMap = null;
        }

        final Map<String, Object> materialMap = new LinkedHashMap<>();
        materialMap.put("source", material.source());
        materialMap.put("tests", material.tests());
        materialMap.put("tests_path", material.testsPath());

        final List<Map<String, Object>> suitesList = suites.stream()
                .map(JacksonManifestWireSize::suiteToMap)
                .toList();

        final Map<String, Object> manifestMap = new LinkedHashMap<>();
        manifestMap.put("schema_version", manifest.schemaVersion());
        manifestMap.put("job_id", jobId);
        if (runnerMap != null) {
            manifestMap.put("runner", runnerMap);
        }
        manifestMap.put("material", materialMap);
        manifestMap.put("overlay", GradingManifest.OVERLAY);
        manifestMap.put("suites", suitesList);
        manifestMap.put("result", result);
        final ManifestComposition composition = manifest.composition();
        if (composition != null) {
            manifestMap.put("components", composition.components().stream()
                    .map(id -> v2ComponentToMap(composition, id)).toList());
            manifestMap.put("selected_components", composition.selectedComponents());
        }
        if (manifest.components() != null) {
            manifestMap.put("components", manifest.components().stream()
                    .map(JacksonManifestWireSize::componentToMap).toList());
            manifestMap.put("selected_components", manifest.components().stream()
                    .filter(c -> c.runner() != null)
                    .map(ManifestComponentSpec::componentId)
                    .toList());
        }

        try {
            final byte[] manifestBytes = json.writeValueAsBytes(manifestMap);
            if (manifestBytes.length > GradingManifest.MAX_BYTES) {
                throw new IllegalArgumentException("manifest exceeds " + GradingManifest.MAX_BYTES
                        + " bytes (320 KiB), got " + manifestBytes.length);
            }

            final Map<String, Object> suitesEnvelope = Map.of(
                    "schema", "sandbox.runner.suites/v1",
                    "suites", suitesList);
            final byte[] suitesBytes = json.writeValueAsBytes(suitesEnvelope);
            if (suitesBytes.length > GradingManifest.MAX_SUITES_BYTES) {
                throw new IllegalArgumentException("suites.json exceeds " + GradingManifest.MAX_SUITES_BYTES
                        + " bytes (256 KiB), got " + suitesBytes.length);
            }
        } catch (final JsonProcessingException ex) {
            throw new IllegalArgumentException("cannot serialize manifest to calculate size: " + ex.getMessage(), ex);
        }
    }

    private static Map<String, Object> suiteToMap(final ManifestSuite suite) {
        final Map<String, Object> sm = new LinkedHashMap<>();
        sm.put("id", suite.id());
        sm.put("classes", suite.classes());
        if (suite.methods() != null) {
            sm.put("methods", suite.methods());
        }
        sm.put("timeout_seconds", suite.timeoutSeconds());
        if (suite.componentId() != null) {
            sm.put("component_id", suite.componentId());
        }
        return sm;
    }

    private static Map<String, Object> v2ComponentToMap(final ManifestComposition composition, final String id) {
        final Map<String, Object> cm = new LinkedHashMap<>();
        cm.put("component_id", id);
        final String sourceRoot = composition.sourceRootOf(id);
        if (sourceRoot != null) {
            cm.put("source_root", sourceRoot);
        }
        return cm;
    }

    private static Map<String, Object> componentToMap(final ManifestComponentSpec component) {
        final Map<String, Object> cm = new LinkedHashMap<>();
        cm.put("component_id", component.componentId());
        if (component.runner() != null) {
            cm.put("source_root", component.sourceRoot());
            cm.put("tests_root", component.testsRoot());
            cm.put("depends_on", component.dependsOn());
            final Map<String, Object> runnerMap = new LinkedHashMap<>();
            runnerMap.put("image", component.runner().image());
            if (component.runner().kind() != null && component.runner().kind() != RunnerKind.JUNIT) {
                runnerMap.put("kind", component.runner().kind().wire());
            }
            final ManifestLimits limits = component.runner().limits();
            final Map<String, Object> limitsMap = new LinkedHashMap<>();
            limitsMap.put("cpus", limits.cpus());
            limitsMap.put("memory_mb", limits.memoryMb());
            limitsMap.put("pids", limits.pids());
            limitsMap.put("timeout_sec", limits.timeoutSec());
            limitsMap.put("max_result_bytes", limits.maxResultBytes());
            limitsMap.put("max_tarball_bytes", limits.maxTarballBytes());
            runnerMap.put("limits", limitsMap);
            cm.put("runner", runnerMap);
        }
        return cm;
    }
}
