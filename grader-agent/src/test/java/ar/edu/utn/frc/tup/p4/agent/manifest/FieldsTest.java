package ar.edu.utn.frc.tup.p4.agent.manifest;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

class FieldsTest {

    private static final JsonMapper MAPPER = JsonMapper.builder().build();

    private static JsonNode json(String text) {
        return MAPPER.readTree(text);
    }

    private static Fields root(String text, String... known) throws ManifestException {
        return Fields.root(json(text), Set.of(known));
    }

    @Test
    void theDocumentMustBeAnObject() {
        assertThatThrownBy(() -> Fields.root(json("[1]"), Set.of("a")))
                .isInstanceOf(ManifestException.class).hasMessage("manifest must be an object");
        assertThatThrownBy(() -> Fields.root(null, Set.of("a")))
                .isInstanceOf(ManifestException.class).hasMessage("manifest must be an object");
    }

    @Test
    void anUnknownKeyIsRejectedAndQuoted() {
        assertThatThrownBy(() -> root("{\"a\":1,\"evil\":2}", "a"))
                .isInstanceOf(ManifestException.class)
                .hasMessage("manifest has an unknown key \"evil\"");
    }

    @Test
    void nestedObjectsReportTheirDottedPath() throws ManifestException {
        Fields fields = root("{\"outer\":{\"inner\":{\"x\":1,\"bad\":2}}}", "outer");
        Fields outer = fields.object("outer", Set.of("inner"));

        assertThat(outer.name("inner")).isEqualTo("outer.inner");
        assertThatThrownBy(() -> outer.object("inner", Set.of("x")))
                .isInstanceOf(ManifestException.class)
                .hasMessage("outer.inner has an unknown key \"bad\"");
    }

    @Test
    void aMissingNestedObjectIsReportedByItsPath() throws ManifestException {
        Fields fields = root("{}", "outer");

        assertThatThrownBy(() -> fields.object("outer", Set.of()))
                .hasMessage("outer must be an object");
    }

    @Test
    void arrayElementsAreNamedByIndex() throws ManifestException {
        Fields fields = root("{\"items\":[{\"a\":1},{\"a\":1,\"zz\":0}]}", "items");

        assertThatThrownBy(() -> fields.objects("items", Set.of("a")))
                .isInstanceOf(ManifestException.class)
                .hasMessage("items[1] has an unknown key \"zz\"");
    }

    @Test
    void objectsReturnsTheElementsInOrder() throws ManifestException {
        List<Fields> items = root("{\"items\":[{\"n\":\"a\"},{\"n\":\"b\"}]}", "items").objects("items", Set.of("n"));

        assertThat(items).hasSize(2);
        assertThat(items.get(0).text("n")).isEqualTo("a");
        assertThat(items.get(1).text("n")).isEqualTo("b");
    }

    @Test
    void objectsRequiresAnArray() throws ManifestException {
        assertThatThrownBy(() -> root("{\"items\":{}}", "items").objects("items", Set.of()))
                .hasMessage("items must be an array");
        assertThatThrownBy(() -> root("{}", "items").objects("items", Set.of()))
                .hasMessage("items must be an array");
    }

    @Test
    void textIsRequiredAndMustBeAString() throws ManifestException {
        assertThat(root("{\"k\":\"v\"}", "k").text("k")).isEqualTo("v");
        assertThatThrownBy(() -> root("{}", "k").text("k")).hasMessage("k is required and must be a string");
        assertThatThrownBy(() -> root("{\"k\":5}", "k").text("k")).hasMessage("k is required and must be a string");
    }

    @Test
    void wholeRejectsFractionsStringsAndNumbersBeyondALong() throws ManifestException {
        assertThat(root("{\"n\":42}", "n").whole("n")).isEqualTo(42L);
        assertThatThrownBy(() -> root("{\"n\":1.5}", "n").whole("n")).hasMessageContaining("whole number");
        assertThatThrownBy(() -> root("{\"n\":\"7\"}", "n").whole("n")).hasMessageContaining("whole number");
        assertThatThrownBy(() -> root("{\"n\":99999999999999999999}", "n").whole("n"))
                .hasMessageContaining("whole number");
        assertThatThrownBy(() -> root("{}", "n").whole("n")).hasMessageContaining("whole number");
    }

    @Test
    void optionalTextIsEmptyWhenAbsentButStrictWhenPresent() throws ManifestException {
        assertThat(root("{}", "k").textOptional("k")).isEmpty();
        assertThat(root("{\"k\":\"v\"}", "k").textOptional("k")).contains("v");
        assertThatThrownBy(() -> root("{\"k\":1}", "k").textOptional("k")).hasMessage("k must be a string");
    }

    @Test
    void optionalWholeIsEmptyWhenAbsentButStrictWhenPresent() throws ManifestException {
        assertThat(root("{}", "n").wholeOptional("n")).isEmpty();
        assertThat(root("{\"n\":9}", "n").wholeOptional("n")).hasValue(9L);
        assertThatThrownBy(() -> root("{\"n\":0.5}", "n").wholeOptional("n")).hasMessage("n must be a whole number");
    }

    @Test
    void numberAcceptsWholeAndDecimalValuesButNotText() throws ManifestException {
        assertThat(root("{\"n\":3}", "n").number("n")).isEqualTo(3.0);
        assertThat(root("{\"n\":0.25}", "n").number("n")).isEqualTo(0.25);
        assertThatThrownBy(() -> root("{\"n\":\"3\"}", "n").number("n"))
                .hasMessage("n is required and must be a number");
    }

    @Test
    void textsHonoursTheRequiredFlag() throws ManifestException {
        assertThat(root("{}", "l").texts("l", false)).isEmpty();
        assertThatThrownBy(() -> root("{}", "l").texts("l", true))
                .hasMessage("l is required and must be an array of strings");
        assertThat(root("{\"l\":[\"a\",\"b\"]}", "l").texts("l", true)).containsExactly("a", "b");
    }

    @Test
    void textsReportsTheIndexOfTheFirstNonStringElement() throws ManifestException {
        assertThatThrownBy(() -> root("{\"l\":[\"a\",2]}", "l").texts("l", false)).hasMessage("l[1] must be a string");
        assertThatThrownBy(() -> root("{\"l\":\"a\"}", "l").texts("l", false))
                .hasMessage("l is required and must be an array of strings");
    }
}
