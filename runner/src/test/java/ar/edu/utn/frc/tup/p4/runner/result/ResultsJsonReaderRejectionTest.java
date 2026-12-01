package ar.edu.utn.frc.tup.p4.runner.result;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

/**
 * {@code results.json} is written next to the student's code, so the reader must refuse anything outside the v1
 * contract with an {@link InvalidResultsException}, and never echo the file in the message.
 */
class ResultsJsonReaderRejectionTest {

    /** A minimal valid document; every case below breaks exactly one thing in it. */
    private static final String VALID = """
            {"schema":"sandbox.runner.results/v1","compilation":{"status":"OK"},\
            "suites":[{"id":"s","status":"COMPLETED","discovered":[{"class_name":"p.T","method_name":"m"}]}],\
            "invocations":[{"suite":"s","class_name":"p.T","method_name":"m","tags":["t"],"status":"PASSED"}]}""";

    private final ResultsJsonReader reader = new ResultsJsonReader();

    private static byte[] utf8(String json) {
        return json.getBytes(StandardCharsets.UTF_8);
    }

    static Stream<Arguments> refusedDocuments() {
        return Stream.of(
                Arguments.of("emptyInput", "", ResultsJsonReader.NOT_A_JSON_OBJECT),
                Arguments.of("literalNull", "null", ResultsJsonReader.NOT_A_JSON_OBJECT),
                Arguments.of("topLevelArray", "[" + VALID + "]", ResultsJsonReader.NOT_A_JSON_OBJECT),
                Arguments.of("truncated", VALID.substring(0, VALID.length() / 2), ResultsJsonReader.NOT_A_JSON_OBJECT),
                Arguments.of("trailingContent", VALID + " {}", ResultsJsonReader.NOT_A_JSON_OBJECT),
                Arguments.of("duplicateKey",
                        VALID.replace("\"compilation\":{\"status\":\"OK\"}",
                                "\"compilation\":{\"status\":\"OK\"},\"compilation\":{\"status\":\"OK\"}"),
                        ResultsJsonReader.NOT_A_JSON_OBJECT),
                Arguments.of("missingSchema", VALID.replace("\"schema\":\"sandbox.runner.results/v1\",", ""),
                        ResultsJsonReader.UNSUPPORTED_SCHEMA),
                Arguments.of("otherSchemaVersion", VALID.replace("results/v1", "results/v3"),
                        ResultsJsonReader.UNSUPPORTED_SCHEMA),
                Arguments.of("v2MissingCpuStall", VALID.replace("results/v1", "results/v2"),
                        ResultsJsonReader.UNEXPECTED_SHAPE),
                Arguments.of("v1WithCpuStall",
                        VALID.replace("\"id\":\"s\"", "\"id\":\"s\",\"cpu_stall_ms\":0,\"wall_ms\":100"),
                        ResultsJsonReader.UNEXPECTED_SHAPE),
                Arguments.of("schemaNotAString",
                        VALID.replace("\"sandbox.runner.results/v1\"", "1"), ResultsJsonReader.UNSUPPORTED_SCHEMA),
                Arguments.of("unknownTopLevelKey", VALID.replace("{\"schema\"", "{\"message\":\"x\",\"schema\""),
                        ResultsJsonReader.UNEXPECTED_SHAPE),
                Arguments.of("unknownInvocationKey", VALID.replace("\"tags\":[\"t\"]", "\"tags\":[\"t\"],\"trace\":\"x\""),
                        ResultsJsonReader.UNEXPECTED_SHAPE),
                Arguments.of("missingInvocationStatus", VALID.replace(",\"status\":\"PASSED\"", ""),
                        ResultsJsonReader.UNEXPECTED_SHAPE),
                Arguments.of("nullTags", VALID.replace("\"tags\":[\"t\"]", "\"tags\":null"),
                        ResultsJsonReader.UNEXPECTED_SHAPE),
                Arguments.of("nullCompilation", VALID.replace("{\"status\":\"OK\"}", "null"),
                        ResultsJsonReader.UNEXPECTED_SHAPE),
                Arguments.of("unknownInvocationStatus", VALID.replace("\"PASSED\"", "\"BOOM\""),
                        ResultsJsonReader.UNEXPECTED_SHAPE),
                Arguments.of("tagsNotAList", VALID.replace("\"tags\":[\"t\"]", "\"tags\":{}"),
                        ResultsJsonReader.UNEXPECTED_SHAPE),
                Arguments.of("nullTagElement", VALID.replace("\"tags\":[\"t\"]", "\"tags\":[null]"),
                        ResultsJsonReader.UNEXPECTED_SHAPE),
                Arguments.of("nullSuiteElement", VALID.replace("\"suites\":[{", "\"suites\":[null,{"),
                        ResultsJsonReader.UNEXPECTED_SHAPE),
                Arguments.of("nullInvocationElement", VALID.replace("\"invocations\":[{", "\"invocations\":[null,{"),
                        ResultsJsonReader.UNEXPECTED_SHAPE),
                Arguments.of("numericInvocationStatus", VALID.replace("\"PASSED\"", "0"),
                        ResultsJsonReader.UNEXPECTED_SHAPE),
                Arguments.of("numericTag", VALID.replace("\"tags\":[\"t\"]", "\"tags\":[1]"),
                        ResultsJsonReader.UNEXPECTED_SHAPE),
                Arguments.of("booleanTag", VALID.replace("\"tags\":[\"t\"]", "\"tags\":[true]"),
                        ResultsJsonReader.UNEXPECTED_SHAPE),
                Arguments.of("numericSuiteIds",
                        VALID.replace("\"id\":\"s\"", "\"id\":1").replace("\"suite\":\"s\"", "\"suite\":1"),
                        ResultsJsonReader.UNEXPECTED_SHAPE),
                Arguments.of("invocationOfUnknownSuite", VALID.replace("{\"suite\":\"s\"", "{\"suite\":\"other\""),
                        ResultsJsonReader.CONTRADICTORY_RESULTS),
                Arguments.of("invocationOfUndiscoveredTest",
                        VALID.replace("\"method_name\":\"m\",\"tags\"", "\"method_name\":\"x\",\"tags\""),
                        ResultsJsonReader.CONTRADICTORY_RESULTS),
                Arguments.of("completedSuiteMissingAnInvocation",
                        VALID.replace("\"invocations\":[{\"suite\":\"s\",\"class_name\":\"p.T\",\"method_name\":\"m\","
                                + "\"tags\":[\"t\"],\"status\":\"PASSED\"}]", "\"invocations\":[]"),
                        ResultsJsonReader.CONTRADICTORY_RESULTS),
                Arguments.of("suitesAfterFailedCompilation", VALID.replace("{\"status\":\"OK\"}", "{\"status\":\"FAILED\"}"),
                        ResultsJsonReader.CONTRADICTORY_RESULTS),
                Arguments.of("duplicateSuiteId",
                        VALID.replace("\"suites\":[{", "\"suites\":[{\"id\":\"s\",\"status\":\"ERROR\",\"discovered\":[]},{"),
                        ResultsJsonReader.CONTRADICTORY_RESULTS));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("refusedDocuments")
    void refusesDocumentsOutsideTheContract(String name, String json, String expectedMessage) {
        assertThatThrownBy(() -> reader.parse(utf8(json)))
                .isInstanceOf(InvalidResultsException.class)
                .hasMessage(expectedMessage);
    }

    @Test
    void theValidBaseDocumentIsAccepted() throws InvalidResultsException {
        assertThat(reader.parse(utf8(VALID)).invocations()).hasSize(1);
    }

    @Test
    void invalidUtf8IsRefused() {
        byte[] bytes = utf8(VALID.replace("\"t\"", "\"__\""));
        int at = new String(bytes, StandardCharsets.UTF_8).indexOf("__");
        bytes[at] = (byte) 0xC3;
        bytes[at + 1] = (byte) 0x28;

        assertThatThrownBy(() -> reader.parse(bytes)).isInstanceOf(InvalidResultsException.class);
    }

    @Test
    void deeplyNestedInputIsRejectedWithoutBlowingTheStack() {
        String nested = "[".repeat(5_000) + "]".repeat(5_000);
        String json = VALID.replace("\"tags\":[\"t\"]", "\"tags\":" + nested);

        assertThatThrownBy(() -> reader.parse(utf8(json))).isInstanceOf(InvalidResultsException.class);
    }

    @Test
    void theCauseChainNeverRepeatsContentFromTheFile() {
        String marker = "leak_me_42";
        String[] hostile = {
            VALID.replace("{\"schema\"", "{\"" + marker + "\":\"x\",\"schema\""),
            VALID.replace("\"PASSED\"", "\"" + marker + "\""),
            VALID.replace("\"compilation\":{\"status\":\"OK\"}",
                    "\"" + marker + "\":1,\"" + marker + "\":2,\"compilation\":{\"status\":\"OK\"}"),
            VALID.replace("\"method_name\":\"m\",\"tags\"", "\"method_name\":\"" + marker + "\",\"tags\"")};

        for (String json : hostile) {
            InvalidResultsException refused = catchRefusal(json);
            for (Throwable link = refused; link != null; link = link.getCause()) {
                assertThat(String.valueOf(link.getMessage())).doesNotContain(marker);
            }
        }
    }

    @Test
    void theCauseKeepsTheOriginalStackTraceButNotItsMessage() {
        String marker = "leak_me_42";
        String[] refusedAfterParsing = {
            VALID.replace("{\"schema\"", "{\"" + marker + "\":\"x\",\"schema\""),
            VALID.replace("\"method_name\":\"m\",\"tags\"", "\"method_name\":\"" + marker + "\",\"tags\""),
            VALID.substring(0, VALID.length() / 2)};

        for (String json : refusedAfterParsing) {
            Throwable cause = catchRefusal(json).getCause();

            assertThat(cause).isNotNull();
            assertThat(cause.getStackTrace()).isNotEmpty();
            assertThat(cause.getMessage()).doesNotContain(marker);
        }
    }

    private InvalidResultsException catchRefusal(String json) {
        try {
            reader.parse(utf8(json));
        } catch (InvalidResultsException e) {
            return e;
        }
        throw new AssertionError("the document was accepted");
    }

    @Test
    void messagesNeverRepeatContentFromTheFile() {
        String marker = "leak_me_42";
        String unknownKey = VALID.replace("{\"schema\"", "{\"" + marker + "\":\"x\",\"schema\"");
        String badSchema = VALID.replace("results/v1", marker);
        String badEnum = VALID.replace("\"PASSED\"", "\"" + marker + "\"");

        for (String json : new String[] {unknownKey, badSchema, badEnum}) {
            assertThatThrownBy(() -> reader.parse(utf8(json)))
                    .isInstanceOf(InvalidResultsException.class)
                    .message().doesNotContain(marker);
        }
    }
}
