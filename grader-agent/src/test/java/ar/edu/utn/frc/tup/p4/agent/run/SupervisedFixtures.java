package ar.edu.utn.frc.tup.p4.agent.run;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.zip.GZIPOutputStream;
import org.apache.commons.compress.archivers.tar.TarArchiveEntry;
import org.apache.commons.compress.archivers.tar.TarArchiveOutputStream;

/** Builds the output of the layer 1 supervisor for the tests, framed the way {@code supervisor.sh} frames it. */
public final class SupervisedFixtures {

    private SupervisedFixtures() {
    }

    /**
     * The standard output of a supervised container.
     *
     * @param nonce        the nonce of the run
     * @param result       the {@code result} of the envelope
     * @param toolExitCode the tool exit code, or null for none
     * @param junitXml     the content of {@code junit.xml}, or null for no report
     * @param stdout       the output of the student
     * @param stderr       the error output of the student
     * @return the framed envelope
     */
    public static String envelope(String nonce, String result, Integer toolExitCode, String junitXml, String stdout,
                                  String stderr) {
        return envelope(nonce, result, toolExitCode, junitXml, stdout, stderr, 0);
    }

    /**
     * The standard output of a supervised container that left processes behind.
     *
     * @param nonce        the nonce of the run
     * @param result       the {@code result} of the envelope
     * @param toolExitCode the tool exit code, or null for none
     * @param junitXml     the content of {@code junit.xml}, or null for no report
     * @param stdout       the output of the student
     * @param stderr       the error output of the student
     * @param surviving    the {@code survivingProcesses} of the envelope
     * @return the framed envelope
     */
    public static String envelope(String nonce, String result, Integer toolExitCode, String junitXml, String stdout,
                                  String stderr, int surviving) {
        String reports = junitXml == null ? "" : reportsTarGzB64("junit.xml", junitXml);
        String json = "{\"schema\":\"sandbox.layer1/v3\",\"result\":\"" + result + "\",\"detail\":\"detail\","
                + "\"toolExitCode\":" + toolExitCode + ",\"survivingProcesses\":" + surviving + ","
                + "\"resources\":{\"evalMs\":1,\"cpuEvalMs\":1},\"reportsTarGzB64\":\"" + reports + "\","
                + "\"stdoutB64\":\"" + b64(stdout) + "\",\"stderrB64\":\"" + b64(stderr) + "\",\"truncated\":false}";
        return "---SANDBOX-" + nonce + "-INICIO---\n" + json + "\n---SANDBOX-" + nonce + "-FIN---\n";
    }

    /**
     * A reports folder with one file, packed as the supervisor does.
     *
     * @param name    the name of the file
     * @param content its content
     * @return the tar.gz in base64
     */
    public static String reportsTarGzB64(String name, String content) {
        byte[] bytes = content.getBytes(StandardCharsets.UTF_8);
        ByteArrayOutputStream tar = new ByteArrayOutputStream();
        try (GZIPOutputStream gzip = new GZIPOutputStream(tar);
             TarArchiveOutputStream out = new TarArchiveOutputStream(gzip)) {
            TarArchiveEntry entry = new TarArchiveEntry("./" + name);
            entry.setSize(bytes.length);
            out.putArchiveEntry(entry);
            out.write(bytes);
            out.closeArchiveEntry();
            out.finish();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return Base64.getEncoder().encodeToString(tar.toByteArray());
    }

    private static String b64(String text) {
        return Base64.getEncoder().encodeToString(text.getBytes(StandardCharsets.UTF_8));
    }

    /**
     * The {@code junit.xml} Vitest writes for the given test cases.
     *
     * @param cases the {@code <testcase>} elements
     * @return the document
     */
    public static String junit(String... cases) {
        return "<?xml version=\"1.0\" encoding=\"UTF-8\" ?>\n<testsuites name=\"vitest tests\">\n"
                + "<testsuite name=\"x\">\n" + String.join("\n", cases) + "\n</testsuite>\n</testsuites>\n";
    }

    /**
     * A {@code <testcase>} element.
     *
     * @param file   the {@code classname}
     * @param name   the {@code name}
     * @param inside what goes inside: empty, {@code <failure/>}, {@code <error/>} or {@code <skipped/>}
     * @return the element
     */
    public static String testcase(String file, String name, String inside) {
        return "<testcase classname=\"" + file + "\" name=\"" + name + "\" time=\"0.001\">" + inside + "</testcase>";
    }
}
