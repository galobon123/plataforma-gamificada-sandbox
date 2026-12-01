package ar.edu.utn.frc.tup.p4.grading.adapter.controller.profile;

import ar.edu.utn.frc.tup.p4.grading.GradingProfileFixtures;
import ar.edu.utn.frc.tup.p4.grading.domain.profile.CardSelector;
import ar.edu.utn.frc.tup.p4.grading.domain.profile.CardType;
import ar.edu.utn.frc.tup.p4.grading.domain.profile.GradingProfile;
import ar.edu.utn.frc.tup.p4.grading.domain.profile.GradingProfileTestFixtures;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class GradingProfilesResponseTest {

    private final JsonMapper httpMapper = JsonMapper.builder().build();

    @Test
    void serializesWithExactKeysMatchingCanonicalExample() {
        final GradingProfilesResponse response = GradingProfilesResponse.from(List.of(GradingProfileTestFixtures.SEED));
        final JsonNode tree = httpMapper.valueToTree(response);

        assertThat(tree.has("profiles")).isTrue();
        assertThat(tree.get("profiles").isArray()).isTrue();
        assertThat(tree.get("profiles")).hasSize(1);

        final JsonNode profile = tree.get("profiles").get(0);

        assertThat(profile.propertyNames()).containsExactlyInAnyOrder(
                "id",
                "display_name",
                "image",
                "desktop_toolchain_image",
                "card_types",
                "limits"
        );

        assertThat(profile.get("id").asText()).isEqualTo("java21-junit");
        assertThat(profile.get("display_name").asText()).isEqualTo("Java 21 + JUnit 5");
        assertThat(profile.get("image").asText()).isEqualTo(
                "ghcr.io/lautarogperez/ms-sandbox-java21-runner@sha256:"
                        + "5accafed554b9e1dc3a8e88c3fdc935a2d3c3dbad90fdefdf494950571cccc65");

        // desktop_toolchain_image is null, not absent
        assertThat(profile.has("desktop_toolchain_image")).isTrue();
        assertThat(profile.get("desktop_toolchain_image").isNull()).isTrue();

        // Server-only fields must NOT be exposed: no cpus, pids, active
        assertThat(profile.has("cpus")).isFalse();
        assertThat(profile.has("pids")).isFalse();
        assertThat(profile.has("active")).isFalse();

        // card_types
        final JsonNode cardTypes = profile.get("card_types");
        assertThat(cardTypes.isArray()).isTrue();
        assertThat(cardTypes).hasSize(2);

        final JsonNode cardType0 = cardTypes.get(0);
        assertThat(cardType0.propertyNames()).containsExactlyInAnyOrder("id", "label", "selectors");
        assertThat(cardType0.get("id").asText()).isEqualTo("methods");
        assertThat(cardType0.get("label").asText()).isEqualTo("Métodos específicos de una clase");

        final JsonNode selectors = cardType0.get("selectors");
        assertThat(selectors.isArray()).isTrue();
        assertThat(selectors).hasSize(2);

        final JsonNode sel0 = selectors.get(0);
        assertThat(sel0.propertyNames()).containsExactlyInAnyOrder("field", "label", "format", "min", "max");
        assertThat(sel0.get("field").asText()).isEqualTo("classes");
        assertThat(sel0.get("label").asText()).isEqualTo("Clase");
        assertThat(sel0.get("format").asText()).isEqualTo("java-binary-name");
        assertThat(sel0.get("min").asInt()).isEqualTo(1);
        assertThat(sel0.get("max").asInt()).isEqualTo(1);

        final JsonNode sel1 = selectors.get(1);
        assertThat(sel1.get("field").asText()).isEqualTo("methods");
        // Scope 6: Do not assert the label text of the methods selector (singular vs plural difference)
        assertThat(sel1.get("format").asText()).isEqualTo("java-identifier");
        assertThat(sel1.get("min").asInt()).isEqualTo(1);
        assertThat(sel1.get("max").asInt()).isEqualTo(100);

        // limits
        final JsonNode limits = profile.get("limits");
        assertThat(limits.propertyNames()).containsExactlyInAnyOrder(
                "min_timeout_sec",
                "default_timeout_sec",
                "max_timeout_sec",
                "timeout_options_sec",
                "min_memory_mb",
                "default_memory_mb",
                "max_memory_mb",
                "memory_options_mb"
        );
        assertThat(limits.get("min_timeout_sec").asInt()).isEqualTo(5);
        assertThat(limits.get("min_memory_mb").asInt()).isEqualTo(256);
        assertThat(limits.get("default_timeout_sec").asInt()).isEqualTo(120);
        assertThat(limits.get("max_timeout_sec").asInt()).isEqualTo(120);
        assertThat(limits.get("default_memory_mb").asInt()).isEqualTo(1024);
        assertThat(limits.get("max_memory_mb").asInt()).isEqualTo(1024);

        final List<Integer> timeoutOptions = new ArrayList<>();
        limits.get("timeout_options_sec").forEach(node -> timeoutOptions.add(node.asInt()));
        assertThat(timeoutOptions).containsExactly(10, 20, 30, 60, 120);

        final List<Integer> memoryOptions = new ArrayList<>();
        limits.get("memory_options_mb").forEach(node -> memoryOptions.add(node.asInt()));
        assertThat(memoryOptions).containsExactly(256, 512, 1024);
    }

    @Test
    void emptyProfilesListSerializesWithEmptyProfilesArray() throws Exception {
        final GradingProfilesResponse response = GradingProfilesResponse.from(List.of());
        final String json = httpMapper.writeValueAsString(response);

        assertThat(json).isEqualTo("{\"profiles\":[]}");
    }

    @Test
    void desktopToolchainImageIsPreservedWhenPresent() {
        final GradingProfile profileWithDesktop = GradingProfileFixtures.withoutMinimums(
                "java21-junit",
                "Java 21 + JUnit 5",
                true,
                "ghcr.io/lautarogperez/ms-sandbox-java21-runner@sha256:"
                        + "5accafed554b9e1dc3a8e88c3fdc935a2d3c3dbad90fdefdf494950571cccc65",
                "ghcr.io/lautarogperez/ms-sandbox-desktop@sha256:"
                        + "5accafed554b9e1dc3a8e88c3fdc935a2d3c3dbad90fdefdf494950571cccc65",
                        null,
                new BigDecimal("2.00"),
                512,
                120,
                1024,
                120,
                1024,
                List.of(10, 20, 30, 60, 120),
                List.of(256, 512, 1024),
                List.of(
                        new CardType("methods", "Métodos específicos de una clase", List.of(
                                new CardSelector("classes", "Clase", "java-binary-name", 1, 1),
                                new CardSelector("methods", "Métodos", "java-identifier", 1, 100)
                        ))
                ), null
        );

        final GradingProfilesResponse response = GradingProfilesResponse.from(List.of(profileWithDesktop));
        final JsonNode tree = httpMapper.valueToTree(response);
        final JsonNode profileNode = tree.get("profiles").get(0);

        assertThat(profileNode.get("desktop_toolchain_image").asText()).isEqualTo(
                "ghcr.io/lautarogperez/ms-sandbox-desktop@sha256:"
                        + "5accafed554b9e1dc3a8e88c3fdc935a2d3c3dbad90fdefdf494950571cccc65");
    }
}
