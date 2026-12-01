package ar.edu.utn.frc.tup.p4.grading.domain.config;

import ar.edu.utn.frc.tup.p4.grading.GradingProfileFixtures;
import ar.edu.utn.frc.tup.p4.grading.adapter.controller.profile.CreateGradingProfileRequest;
import ar.edu.utn.frc.tup.p4.grading.domain.manifest.RunnerKind;
import ar.edu.utn.frc.tup.p4.grading.domain.profile.CardSelector;
import ar.edu.utn.frc.tup.p4.grading.domain.profile.CardType;
import ar.edu.utn.frc.tup.p4.grading.domain.profile.GradingProfile;
import java.math.BigDecimal;
import java.util.List;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;

/** Kind, syntax and family rules of every runtime are in TestRuntimeConformanceTest; this is the C# grading.yml. */
class DotnetProfileTest {
    @Test
    void portableRegistrationTemplateUsesTheActualHttpDtoAndDomainOnEveryPlatform() throws Exception {
        Path root = Path.of("").toAbsolutePath();
        while (root != null && !Files.isRegularFile(root.resolve("images/dotnet10-mstest/profile.template.json"))) {
            root = root.getParent();
        }
        assertThat(root).isNotNull();
        var mapper = JsonMapper.builder().build();
        var json = (ObjectNode) mapper.readTree(
                Files.readString(root.resolve("images/dotnet10-mstest/profile.template.json")));
        json.put("image", GradingProfileFixtures.TEST_IMAGE);
        var request = mapper.treeToValue(json, CreateGradingProfileRequest.class);
        var profile = request.toDomain();
        assertThat(profile.runnerKind()).isEqualTo(RunnerKind.DOTNET);
        assertThat(profile.active()).isFalse();
        assertThat(profile.defaultMemoryMb()).isEqualTo(512);
        assertThat(profile.maxMemoryMb()).isEqualTo(1024);
        assertThat(profile.memoryOptionsMb()).containsExactly(512, 1024);
        assertThat(profile.timeoutOptionsSec()).containsExactly(30, 60);
    }
    @Test
    @EnabledOnOs(OS.WINDOWS)
    void generatedRegistrationPayloadUsesTheActualHttpDtoAndDomainInvariants() throws Exception {
        Path root = Path.of("").toAbsolutePath();
        while (!Files.isRegularFile(root.resolve("images/dotnet10-mstest/profile.ps1"))) {
            root = root.getParent();
            if (root == null) {
                throw new IllegalStateException("profile generator not found");
            }
        }
        Process process = new ProcessBuilder("powershell.exe", "-NoProfile", "-NonInteractive", "-File",
                root.resolve("images/dotnet10-mstest/profile.ps1").toString(),
                "-Image", GradingProfileFixtures.TEST_IMAGE, "-DesktopImage", GradingProfileFixtures.TEST_IMAGE).start();
        assertThat(process.waitFor(20, TimeUnit.SECONDS)).isTrue();
        assertThat(process.exitValue()).isZero();
        String json = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        var request = JsonMapper.builder().build().readValue(json, CreateGradingProfileRequest.class);
        GradingProfile profile = request.toDomain();
        assertThat(profile.active()).isFalse();
        assertThat(profile.runnerKind()).isEqualTo(RunnerKind.DOTNET);
        assertThat(profile.defaultMemoryMb()).isEqualTo(512);
        assertThat(profile.maxMemoryMb()).isEqualTo(1024);
        assertThat(profile.memoryOptionsMb()).containsExactly(512, 1024);
        assertThat(profile.timeoutOptionsSec()).containsExactly(30, 60);
        assertThat(profile.desktopToolchainImage()).isEqualTo(GradingProfileFixtures.TEST_IMAGE);
    }

    @Test
    void aDotnetGradingYmlIsParsedWithItsProfile() {
        GradingProfile profile = profile(List.of(new CardType("class", "Class", List.of(
                new CardSelector("classes", "Type", CardSelector.DOTNET_TYPE_NAME, 1, 1)))));
        var parser = new GradingYamlParser(GradingProfileFixtures.policy(GradingProfileFixtures.catalog(profile)));
        assertThat(parser.parse("""
                schemaVersion: 1
                profile: dotnet10-mstest
                limits: {timeoutSec: 30, memoryMb: 512}
                suites:
                  - id: addition
                    name: Addition
                    points: 100
                    select: {classes: [Exercise.Hidden.AdditionTests], methods: [Adds]}
                    scoring: proportional
                """).getProfile()).isEqualTo("dotnet10-mstest");
    }

    private static GradingProfile profile(List<CardType> cards) {
        return GradingProfileFixtures.withoutMinimums("dotnet10-mstest", ".NET 10 + MSTest", true, GradingProfileFixtures.TEST_IMAGE,
                null, null, new BigDecimal("1.00"), 128, 60, 512, 60, 1024,
                List.of(30, 60), List.of(512, 1024), cards, "10.0.401/MSTest4.0.2");
    }
}
