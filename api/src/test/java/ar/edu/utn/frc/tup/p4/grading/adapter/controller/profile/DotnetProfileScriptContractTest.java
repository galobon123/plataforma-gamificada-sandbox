package ar.edu.utn.frc.tup.p4.grading.adapter.controller.profile;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.p4.grading.domain.profile.CardSelector;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.lang.reflect.RecordComponent;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;

/**
 * The admin payload that images/dotnet10-mstest/profile.ps1 emits (the profile.template.json plus the fields the
 * script adds) keeps the field names of the admin API.
 */
class DotnetProfileScriptContractTest {

    private static final Pattern ADDED = Pattern.compile("-NotePropertyName ([a-z_]+)");

    private static Path imageFile(final String name) {
        final Path fromModule = Path.of("..", "images", "dotnet10-mstest", name);
        return Files.exists(fromModule) ? fromModule : Path.of("images", "dotnet10-mstest", name);
    }

    private static String script() throws IOException {
        return Files.readString(imageFile("profile.ps1"), StandardCharsets.UTF_8);
    }

    private static JsonNode template() throws IOException {
        return new ObjectMapper().readTree(Files.readString(imageFile("profile.template.json"), StandardCharsets.UTF_8));
    }

    private static Set<String> fieldNames(final JsonNode node) {
        final Set<String> names = new TreeSet<>();
        node.fieldNames().forEachRemaining(names::add);
        return names;
    }

    private static Set<String> wireNames(final Class<? extends Record> type) {
        return Arrays.stream(type.getRecordComponents()).map(DotnetProfileScriptContractTest::wireName)
                .collect(Collectors.toCollection(TreeSet::new));
    }

    private static String wireName(final RecordComponent component) {
        final JsonProperty property = component.getAccessor().getAnnotation(JsonProperty.class);
        return property == null || property.value().isEmpty() ? component.getName() : property.value();
    }

    private static Set<String> addedByTheScript() throws IOException {
        final Set<String> found = new TreeSet<>();
        final Matcher matcher = ADDED.matcher(script());
        while (matcher.find()) {
            found.add(matcher.group(1));
        }
        return found;
    }

    private static Iterable<JsonNode> cards() throws IOException {
        return template().path("card_types");
    }

    private static Set<String> selectorFormats() throws IOException {
        final Set<String> formats = new TreeSet<>();
        for (final JsonNode card : cards()) {
            card.path("selectors").forEach(selector -> formats.add(selector.path("format").asText()));
        }
        return formats;
    }

    @Test
    void theProfileFieldsAreTheFieldsOfTheCreateRequest() throws IOException {
        final Set<String> emitted = fieldNames(template());
        emitted.addAll(addedByTheScript());

        assertThat(emitted).isEqualTo(wireNames(CreateGradingProfileRequest.class));
    }

    @Test
    void theCardAndSelectorFieldsAreTheFieldsOfTheirRequests() throws IOException {
        final Set<String> cardFields = new TreeSet<>();
        final Set<String> selectorFields = new TreeSet<>();
        for (final JsonNode card : cards()) {
            cardFields.addAll(fieldNames(card));
            card.path("selectors").forEach(selector -> selectorFields.addAll(fieldNames(selector)));
        }

        assertThat(cardFields).isEqualTo(wireNames(CardTypeRequest.class));
        assertThat(selectorFields).isEqualTo(wireNames(CardSelectorRequest.class));
    }

    @Test
    void everySelectorFormatIsAnAllowedDotnetFormat() throws IOException {
        final Set<String> formats = selectorFormats();

        assertThat(formats).containsExactlyInAnyOrder(CardSelector.DOTNET_TYPE_NAME, CardSelector.DOTNET_METHOD_NAME);
    }

    @Test
    void theProfileIsEmittedInactive() throws IOException {
        // The test never runs profile.ps1 (PowerShell may not be on the test host), so it can only
        // check the static files: the template's own default, and that the script does not add an
        // `active` field of its own (addedByTheScript() mirrors every `-NotePropertyName` the script
        // injects) that would override that default at emission time.
        assertThat(template().path("active").isBoolean()).isTrue();
        assertThat(template().path("active").asBoolean()).isFalse();
        assertThat(addedByTheScript()).doesNotContain("active");
    }
}
