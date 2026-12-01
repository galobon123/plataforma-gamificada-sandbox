package ar.edu.utn.frc.tup.p4.grading.domain.config;

import ar.edu.utn.frc.tup.p4.grading.GradingProfileFixtures;
import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * A grading.yml is written by hand, so a hostile or merely careless document must end in a stable
 * {@link GradingParseException} (a 4xx for the teacher), never in a raw parser exception (a 500).
 */
class GradingYamlHostileInputTest {

    private static final String HEAD = "schemaVersion: 1\nprofile: java21-junit\n";

    private static final String VALID_SUITE = """
            suites:
              - id: basicos
                name: Basicos
                points: 100
                select: { classes: [ej4.BasicTest] }
                scoring: proportional
            """;

    private final GradingYamlParser parser = new GradingYamlParser(GradingProfileFixtures.policy());

    @DisplayName("An explicit tag whose payload does not fit it is a syntax error, not a raw exception")
    @ParameterizedTest(name = "[{index}] image: {0}")
    @ValueSource(strings = {"!!int abc", "!!float abc", "!!int 0x", "!!binary '%%%'", "!!str [a]", "!!seq {a: 1}",
            "!!map [a]"})
    void explicitTagWithInvalidPayloadIsASyntaxError(final String scalar) {
        final String yaml = HEAD + "image: " + scalar + "\n" + VALID_SUITE;

        assertThatThrownBy(() -> parser.parse(yaml))
                .isExactlyInstanceOf(GradingParseException.class)
                .hasMessageStartingWith("Invalid grading YAML syntax");
    }

    @DisplayName("The same tag error is a syntax error in every input flavour (stream, stored)")
    @Test
    void explicitTagErrorIsStableForStreamAndStoredToo() {
        final String yaml = HEAD + "limits: { timeoutSec: !!int abc }\n" + VALID_SUITE;

        assertThatThrownBy(() -> parser.parse(new ByteArrayInputStream(yaml.getBytes(StandardCharsets.UTF_8))))
                .isExactlyInstanceOf(GradingParseException.class);
        assertThatThrownBy(() -> parser.parseStored(yaml)).isExactlyInstanceOf(GradingParseException.class);
    }

    @DisplayName("The draft checker reports the tag error as a syntax issue on the whole document")
    @Test
    void checkerReportsExplicitTagErrorAsYamlSyntax() {
        final String yaml = HEAD + "limits: { timeoutSec: !!int abc }\n" + VALID_SUITE;

        final GradingCheckReport report = GradingConfigChecker.check(yaml, GradingProfileFixtures.policy());

        assertThat(report.issues()).singleElement().satisfies(issue -> {
            assertThat(issue.field()).isEqualTo("grading_config");
            assertThat(issue.rule()).isEqualTo(GradingRule.YAML_SYNTAX);
        });
    }

    static Stream<Arguments> hostileDocuments() {
        return Stream.of(
                Arguments.of("aliases that multiply a collection",
                        HEAD + "base: &b [1]\nimage: [" + "*b,".repeat(100) + "*b]\n" + VALID_SUITE),
                Arguments.of("nesting deeper than the limit",
                        HEAD + "image: " + "[".repeat(300) + "]".repeat(300) + "\n" + VALID_SUITE),
                Arguments.of("a duplicated root key", HEAD + "profile: java21-junit\n" + VALID_SUITE),
                Arguments.of("a duplicated key inside a suite",
                        HEAD + VALID_SUITE.replace("points: 100", "points: 100\n    points: 5")),
                Arguments.of("a tab as indentation", HEAD + "suites:\n\t- id: basicos\n"),
                Arguments.of("two documents in the stream", HEAD + VALID_SUITE + "---\nextra: 1\n"),
                Arguments.of("a global tag that names a Java class",
                        HEAD + "image: !!java.lang.ProcessBuilder [calc]\n" + VALID_SUITE),
                Arguments.of("a control character", HEAD + "image: \u0001\n" + VALID_SUITE));
    }

    @DisplayName("A scalar over the SnakeYAML code point limit is a syntax error in the parser")
    @Test
    void scalarOverTheCodePointLimitIsASyntaxError() {
        final String yaml = HEAD + "image: " + "x".repeat(4_000_000) + "\n" + VALID_SUITE;

        assertThatThrownBy(() -> parser.parse(yaml))
                .isExactlyInstanceOf(GradingParseException.class)
                .hasMessageStartingWith("Invalid grading YAML syntax");
    }

    @DisplayName("The checker rejects a document over the byte cap as too long, before parsing it")
    @Test
    void checkerRejectsADocumentOverTheByteCapAsTooLong() {
        final String yaml = HEAD + "image: " + "x".repeat(GradingConfig.MAX_YAML_BYTES) + "\n" + VALID_SUITE;

        final GradingCheckReport report = GradingConfigChecker.check(yaml, GradingProfileFixtures.policy());

        assertThat(report.issues()).singleElement().satisfies(issue -> {
            assertThat(issue.rule()).isEqualTo(GradingRule.TOO_LONG);
            assertThat(issue.params()).containsEntry("max", GradingConfig.MAX_YAML_BYTES);
        });
    }

    @DisplayName("A hostile document is a syntax error in the parser")
    @ParameterizedTest(name = "{0}")
    @MethodSource("hostileDocuments")
    void hostileDocumentIsASyntaxError(final String name, final String yaml) {
        assertThatThrownBy(() -> parser.parse(yaml))
                .as(name)
                .isExactlyInstanceOf(GradingParseException.class)
                .hasMessageStartingWith("Invalid grading YAML syntax");
    }

    @DisplayName("A hostile document is a syntax issue for the draft checker too")
    @ParameterizedTest(name = "{0}")
    @MethodSource("hostileDocuments")
    void hostileDocumentIsASyntaxIssueInTheChecker(final String name, final String yaml) {
        final GradingCheckReport report = GradingConfigChecker.check(yaml, GradingProfileFixtures.policy());

        assertThat(report.issues()).as(name).extracting(GradingIssue::rule).containsExactly(GradingRule.YAML_SYNTAX);
    }

    @DisplayName("A stream that is not valid UTF-8 is a syntax error, not a charset exception")
    @Test
    void streamWithInvalidUtf8IsASyntaxError() {
        final byte[] latin1 = (HEAD + "image: café\n" + VALID_SUITE).getBytes(StandardCharsets.ISO_8859_1);

        assertThatThrownBy(() -> parser.parse(new ByteArrayInputStream(latin1)))
                .isExactlyInstanceOf(GradingParseException.class)
                .hasMessageStartingWith("Invalid grading YAML syntax");
    }
}
