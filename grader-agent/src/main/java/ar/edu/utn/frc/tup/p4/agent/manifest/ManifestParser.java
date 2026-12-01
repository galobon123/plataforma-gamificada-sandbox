package ar.edu.utn.frc.tup.p4.agent.manifest;

import ar.edu.utn.frc.tup.p4.agent.config.AgentConfig;
import ar.edu.utn.frc.tup.p4.agent.run.RunnerContainer;
import ar.edu.utn.frc.tup.p4.agent.run.RunnerLimits;
import ar.edu.utn.frc.tup.p4.runner.suites.SuitesFile;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import tools.jackson.core.JacksonException;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Turns the manifest bytes into a {@link JobManifest}. The input is untrusted:
 * an unknown or repeated key, a wrong type or a missing field is refused.
 */
public final class ManifestParser {

    /** Most bytes of a manifest: the suites file plus room for the rest. */
    public static final int MAX_BYTES = SuitesFile.MAX_BYTES + 64 * 1024;

    /** Smallest total timeout, in seconds. */
    private static final long MIN_TIMEOUT_SEC = 1;
    /** Most characters of an image reference. */
    private static final int MAX_IMAGE_LENGTH = 512;

    /** Keys of the document. */
    private static final Set<String> TOP_KEYS = Set.of(
            "schema_version", "job_id", "runner", "material", "overlay", "suites", "result",
            "components", "selected_components");
    /** Keys of the runner section. */
    static final Set<String> RUNNER_KEYS = Set.of("image", "limits", "kind");
    /** Keys of the limits. */
    static final Set<String> LIMIT_KEYS = Set.of(
            "cpus", "memory_mb", "pids", "timeout_sec", "max_result_bytes", "max_tarball_bytes");
    /** Keys of the material section. */
    private static final Set<String> MATERIAL_KEYS = Set.of("source", "tests", "tests_path");

    /** Reads the JSON as a tree, refusing a repeated key and trailing content. */
    private static final JsonMapper MAPPER = JsonMapper.builder()
            .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
            .build();

    private ManifestParser() {
    }

    /**
     * Parses and validates the manifest.
     *
     * @param content the bytes the server sent
     * @param expectedJobId the job id the agent was started with
     * @return the validated manifest
     * @throws ManifestException if the content breaks the contract
     */
    public static JobManifest parse(byte[] content, String expectedJobId) throws ManifestException {
        if (content.length > MAX_BYTES) {
            throw new ManifestException("manifest has " + content.length + " bytes and the most is " + MAX_BYTES);
        }
        Fields root = Fields.root(readTree(content), TOP_KEYS);
        long schema = ManifestCompositions.version(root);
        String jobId = jobId(root, expectedJobId);
        if (schema == ManifestCompositions.PER_COMPONENT_VERSION) {
            ManifestCompositions.ComponentsRead parsed = ManifestCompositions.components(root, schema);
            Map<String, RunnerKind> kindByComponent = parsed.specs().stream()
                    .filter(component -> component.runner() != null)
                    .collect(Collectors.toMap(ManifestComponentSpec::componentId, component -> component.runner().kind()));
            ManifestGrading grading = ManifestSuites.readPerComponent(root, overlay(root), kindByComponent);
            return new JobManifest(jobId, null, paths(root, jobId), grading,
                    null, parsed.specs(), parsed.suiteComponents());
        }
        ManifestRunner runner = runner(root);
        ManifestCompositions.ComponentsRead parsed = ManifestCompositions.components(root, schema);
        return new JobManifest(jobId, runner, paths(root, jobId), grading(root, runner.kind()),
                ManifestCompositions.of(root, schema), parsed.specs(), parsed.suiteComponents());
    }

    private static JsonNode readTree(byte[] content) throws ManifestException {
        String text;
        try {
            text = StandardCharsets.UTF_8.newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(content)).toString();
        } catch (CharacterCodingException e) {
            throw new ManifestException("manifest is not valid UTF-8", e);
        }
        try {
            return MAPPER.readTree(text);
        } catch (JacksonException e) {
            throw malformed(e);
        }
    }

    // The cause is not chained: its message repeats the untrusted text.
    private static ManifestException malformed(JacksonException failure) {
        var at = failure.getLocation();
        return new ManifestException("manifest is not valid JSON or repeats a key"
                + (at == null ? "" : " (line " + at.getLineNr() + ", column " + at.getColumnNr() + ")"));
    }

    private static String jobId(Fields root, String expected) throws ManifestException {
        String jobId = root.text("job_id");
        if (!AgentConfig.isValidJobId(jobId)) {
            throw new ManifestException("job_id must match [A-Za-z0-9_-]{1,64}");
        }
        if (!jobId.equals(expected)) {
            throw new ManifestException("job_id is not the job this agent was started for");
        }
        return jobId;
    }

    private static ManifestGrading grading(Fields root, RunnerKind kind) throws ManifestException {
        Overlay overlay = overlay(root);
        return kind == RunnerKind.VITEST
                ? new ManifestGrading(overlay, ManifestSuites.readVitest(root))
                : new ManifestGrading(overlay, ManifestSuites.read(root));
    }

    private static ManifestRunner runner(Fields root) throws ManifestException {
        return runnerOf(root.object("runner", RUNNER_KEYS));
    }

    static ManifestRunner runnerOf(Fields runner) throws ManifestException {
        String image = runner.text("image");
        if (image.length() > MAX_IMAGE_LENGTH || !RunnerContainer.isPinned(image)) {
            throw new ManifestException("runner.image must be name@sha256:<64 lowercase hex>");
        }
        Fields limits = runner.object("limits", LIMIT_KEYS);
        long maxResultBytes = limits.whole("max_result_bytes");
        if (maxResultBytes < ManifestRunner.MIN_RESULT_BYTES) {
            throw new ManifestException("runner.limits.max_result_bytes must be positive");
        }
        return new ManifestRunner(image, limits(limits), maxResultBytes, TarballCap.read(limits), kind(runner));
    }

    // A manifest without the key is a Java job: it is what every manifest was before the key existed.
    private static RunnerKind kind(Fields runner) throws ManifestException {
        Optional<String> wire = runner.textOptional("kind");
        if (wire.isEmpty()) {
            return RunnerKind.JUNIT;
        }
        return RunnerKind.fromWire(wire.get())
                .orElseThrow(() -> new ManifestException("runner.kind is not a known value"));
    }

    private static RunnerLimits limits(Fields limits) throws ManifestException {
        double cpus = limits.number("cpus");
        long memoryMb = limits.whole("memory_mb");
        long pids = limits.whole("pids");
        long timeoutSec = limits.whole("timeout_sec");
        if (timeoutSec < MIN_TIMEOUT_SEC || timeoutSec > Integer.MAX_VALUE) {
            throw new ManifestException("runner.limits.timeout_sec is out of range");
        }
        try {
            return new RunnerLimits(cpus, memoryMb, pids, (int) timeoutSec);
        } catch (IllegalArgumentException e) {
            throw new ManifestException("runner.limits: " + e.getMessage(), e);
        }
    }

    private static ManifestPaths paths(Fields root, String jobId) throws ManifestException {
        Fields material = root.object("material", MATERIAL_KEYS);
        return new ManifestPaths(path(material, "source", jobId), path(material, "tests", jobId),
                testsPath(material), path(root, "result", jobId));
    }

    private static String path(Fields fields, String key, String jobId) throws ManifestException {
        String path = fields.text(key);
        if (!ApiPaths.isSafe(path) || !ApiPaths.isOfJob(path, jobId)) {
            throw new ManifestException(fields.name(key) + " must be an absolute API path of at most "
                    + ApiPaths.MAX_LENGTH + " safe characters under /grading-jobs/{job_id}/");
        }
        return path;
    }

    private static String testsPath(Fields material) throws ManifestException {
        String folder = material.text("tests_path");
        if (!ApiPaths.isSafeFolder(folder)) {
            throw new ManifestException(material.name("tests_path") + " must be a relative folder of at most "
                    + ApiPaths.MAX_LENGTH + " characters, without empty or dot segments");
        }
        return folder;
    }

    private static Overlay overlay(Fields root) throws ManifestException {
        String value = root.text("overlay");
        for (Overlay overlay : Overlay.values()) {
            if (overlay.name().equals(value)) {
                return overlay;
            }
        }
        throw new ManifestException("overlay is not a known value");
    }
}
