package ar.edu.utn.frc.tup.p4.agent.run;

import ar.edu.utn.frc.tup.p4.agent.result.Evidence;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.Objects;
import java.util.Optional;
import java.util.zip.GZIPInputStream;
import org.apache.commons.compress.archivers.tar.TarArchiveEntry;
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * What the layer 1 supervisor wrote on stdout: the {@code sandbox.layer1/v3} envelope between the two lines framed by
 * the nonce ({@code 04-ejecutor.md} section 7). The envelope is not trusted beyond its shape: the output of the student
 * travels inside it as base64, so it cannot close the frame, and the nonce never reached the container's environment.
 *
 * @param result       how the run ended as a process: FINISHED, COMPILE_TIMEOUT, OUT_OF_MEMORY, CPU_LIMIT, WALL_LIMIT...
 * @param detail       the supervisor's explanation of the result
 * @param toolExitCode exit code the runner script left for the tool, or null when it left none
 * @param survivingProcesses processes the supervisor still found after the runner returned (0 when absent)
 * @param junitXml     the {@code junit.xml} of the reports, absent when the run left none
 * @param evidence     stdout and stderr of the student, for the professor only
 */
public record SupervisedReport(String result, String detail, Integer toolExitCode, int survivingProcesses,
                               Optional<byte[]> junitXml,
                               Evidence evidence) {

    /** Schema of the envelope this agent reads. */
    static final String SCHEMA = "sandbox.layer1/v3";
    /** Most bytes read from the report archive after decompressing. */
    static final long MAX_REPORT_BYTES = 8L * 1024 * 1024;
    /** Closes the frame of the envelope, without the nonce. */
    private static final String FRAME = "---SANDBOX-";

    /** Reads the envelope; the same limits as the supervisor's own JSON. */
    private static final JsonMapper MAPPER = JsonMapper.builder().build();

    /** All parts but the exit code are required. */
    public SupervisedReport {
        Objects.requireNonNull(result, "result");
        Objects.requireNonNull(detail, "detail");
        Objects.requireNonNull(junitXml, "junitXml");
        Objects.requireNonNull(evidence, "evidence");
    }

    /**
     * Finds and reads the envelope of a Vitest run.
     *
     * @param stdout the standard output of the container
     * @param nonce  the nonce sent on stdin
     * @return the report
     * @throws RunException if the frame or the envelope is missing, or its schema is not the one this agent reads
     */
    public static SupervisedReport parse(String stdout, String nonce) throws RunException {
        return parse(stdout, nonce, SupervisedJob.RuntimeKind.VITEST.reportName());
    }

    /** Reads a named tool report without changing the supervisor envelope.
     * @param stdout framed output
     * @param nonce correlation secret
     * @param reportName exact report filename
     * @return decoded report
     * @throws RunException for malformed envelopes
     */
    public static SupervisedReport parse(String stdout, String nonce, String reportName) throws RunException {
        String start = FRAME + nonce + "-INICIO---\n";
        String end = "\n" + FRAME + nonce + "-FIN---";
        int from = stdout.indexOf(start);
        int to = from < 0 ? -1 : stdout.indexOf(end, from + start.length());
        if (to < 0) {
            throw new RunException("supervisor envelope is missing from the output");
        }
        JsonNode json;
        try {
            json = MAPPER.readTree(stdout.substring(from + start.length(), to));
        } catch (JacksonException e) {
            throw refused("supervisor envelope is not valid JSON", e);
        }
        if (!json.isObject() || !SCHEMA.equals(text(json, "schema"))) {
            throw new RunException("supervisor envelope has an unknown schema");
        }
        JsonNode tool = json.get("toolExitCode");
        Integer toolExitCode = tool != null && tool.isInt() ? tool.asInt() : null;
        Evidence evidence = new Evidence(decode(text(json, "stdoutB64")), decode(text(json, "stderrB64")),
                json.path("truncated").asBoolean(false));
        return new SupervisedReport(text(json, "result"), text(json, "detail"), toolExitCode,
                json.path("survivingProcesses").asInt(0),
                report(text(json, "reportsTarGzB64"), reportName), evidence);
    }

    // The messages of the parsers can quote the envelope: only the kind of the failure is kept, not the cause.
    private static RunException refused(String message, Exception failure) {
        return new RunException(message + " (" + failure.getClass().getSimpleName() + ")");
    }

    private static String text(JsonNode json, String key) {
        JsonNode value = json.get(key);
        return value != null && value.isString() ? value.asString() : "";
    }

    private static String decode(String base64) throws RunException {
        try {
            return new String(Base64.getDecoder().decode(base64), StandardCharsets.UTF_8);
        } catch (IllegalArgumentException e) {
            throw refused("supervisor envelope has an output that is not base64", e);
        }
    }

    // The named file of the packed reports; empty when absent. A reports folder that is not a tar.gz is a failure.
    private static Optional<byte[]> report(String base64, String reportName) throws RunException {
        if (base64.isEmpty()) {
            return Optional.empty();
        }
        try (TarArchiveInputStream in = new TarArchiveInputStream(
                new GZIPInputStream(new ByteArrayInputStream(Base64.getDecoder().decode(base64))))) {
            TarArchiveEntry entry = in.getNextEntry();
            while (entry != null) {
                String name = entry.getName().startsWith("./") ? entry.getName().substring(2) : entry.getName();
                if (reportName.equals(name) && entry.isFile()) {
                    return Optional.of(read(in, entry.getSize()));
                }
                entry = in.getNextEntry();
            }
            return Optional.empty();
        } catch (IOException | IllegalArgumentException e) {
            throw refused("supervisor envelope has reports that could not be read", e);
        }
    }

    private static byte[] read(TarArchiveInputStream in, long size) throws IOException, RunException {
        if (size > MAX_REPORT_BYTES) {
            throw new RunException("supervisor envelope has a report over the limit");
        }
        return in.readNBytes((int) size);
    }
}
