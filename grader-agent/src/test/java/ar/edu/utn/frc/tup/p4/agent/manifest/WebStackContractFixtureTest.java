package ar.edu.utn.frc.tup.p4.agent.manifest;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Sandbox copy of the full-stack stack contract fixture (version 1). Practical owns the strict validator; here
 * the copy is pinned by digest so a drift in either repository fails in its own build, every owned key is
 * snake_case, and each stack names a grading profile whose runner kind exists.
 */
class WebStackContractFixtureTest {

    /** Digest of the Practical copy, with LF line endings. Both repositories pin the same value. */
    private static final String FIXTURE_SHA256 = "fbd6c74ae50f020eb594489cdc689532b3f13fc00420b84b5a54ab552ea00f7f";

    private static final Pattern SNAKE_CASE = Pattern.compile("[a-z][a-z0-9]*(_[a-z0-9]+)*");

    private static final Map<String, RunnerKind> KIND_OF_PROFILE = Map.of("java21-junit", RunnerKind.JUNIT,
            "java21-spring", RunnerKind.JAVA_WEB, "dotnet10-mstest", RunnerKind.DOTNET, "node22-vitest", RunnerKind.VITEST);

    private static String text() throws IOException {
        Path root = Path.of("").toAbsolutePath();
        while (!Files.isRegularFile(root.resolve("test-fixtures/fullstack/web-stacks-v1.json"))) {
            root = root.getParent();
            if (root == null) {
                throw new IllegalStateException("fixture not found");
            }
        }
        return Files.readString(root.resolve("test-fixtures/fullstack/web-stacks-v1.json"))
                .replace("\r\n", "\n");
    }

    private static void collectKeys(JsonNode node, List<String> keys) {
        if (node.isObject()) {
            for (Map.Entry<String, JsonNode> entry : node.properties()) {
                keys.add(entry.getKey());
                collectKeys(entry.getValue(), keys);
            }
        } else if (node.isArray()) {
            node.forEach(item -> collectKeys(item, keys));
        }
    }

    @Test
    void copyIsPinnedByDigest() throws Exception {
        String digest = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                .digest(text().getBytes(StandardCharsets.UTF_8)));

        assertThat(digest).isEqualTo(FIXTURE_SHA256);
    }

    @Test
    void everyOwnedKeyIsSnakeCase() throws Exception {
        List<String> keys = new ArrayList<>();
        collectKeys(JsonMapper.builder().build().readTree(text()), keys);

        assertThat(keys).isNotEmpty().allMatch(key -> SNAKE_CASE.matcher(key).matches());
    }

    @Test
    void everyStackNamesAProfileWhoseRunnerKindExists() throws Exception {
        JsonNode stacks = JsonMapper.builder().build().readTree(text()).get("stacks");

        assertThat(stacks).hasSize(10);
        stacks.forEach(stack -> {
            RunnerKind kind = KIND_OF_PROFILE.get(stack.get("grading_profile").asString());
            assertThat(kind).as(stack.get("id").asString()).isNotNull();
            assertThat(RunnerKind.fromWire(kind.wire())).contains(kind);
        });
    }

    @Test
    void serviceKindsAreTheDotnetRunnerAndTheRefusedJavaOne() {
        assertThat(RunnerKind.values()).extracting(RunnerKind::wire)
                .containsExactly("junit", "vitest", "dotnet", "dotnet_web", "java_web");
        assertThat(RunnerKind.values()).filteredOn(RunnerKind::isService)
                .containsExactly(RunnerKind.DOTNET_WEB, RunnerKind.JAVA_WEB);
    }
}
