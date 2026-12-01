package ar.edu.utn.frc.tup.p4.grading.usecase;

import ar.edu.utn.frc.tup.p4.executions.domain.GradingInputs;
import ar.edu.utn.frc.tup.p4.executions.domain.RepoRef;
import ar.edu.utn.frc.tup.p4.grading.GradingProfileFixtures;
import ar.edu.utn.frc.tup.p4.grading.domain.GradingJob;
import ar.edu.utn.frc.tup.p4.grading.domain.composition.CompositionPlan;
import ar.edu.utn.frc.tup.p4.grading.domain.config.GradingConfig;
import ar.edu.utn.frc.tup.p4.grading.domain.config.GradingSelect;
import ar.edu.utn.frc.tup.p4.grading.domain.config.GradingSuite;
import ar.edu.utn.frc.tup.p4.grading.domain.config.InvalidGradingConfigurationException;
import ar.edu.utn.frc.tup.p4.grading.domain.config.ScoringMode;
import ar.edu.utn.frc.tup.p4.grading.domain.config.SelectorSyntax;
import ar.edu.utn.frc.tup.p4.grading.domain.config.SuiteVisibility;
import ar.edu.utn.frc.tup.p4.grading.domain.port.GradingProfileCatalog;
import ar.edu.utn.frc.tup.p4.grading.domain.profile.ToolSnapshot;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ComponentSelectorSyntaxValidatorTest {

    private final GradingProfileCatalog catalog = GradingProfileFixtures.catalog(
            GradingProfileFixtures.JAVA21_DEFAULT,
            GradingProfileFixtures.JAVA_SPRING,
            GradingProfileFixtures.NODE22_VITEST);

    private static GradingJob job(final String profileId) {
        return GradingJob.pending(1L, UUID.randomUUID(), new GradingInputs(
                new RepoRef("org/source", "main"), new RepoRef("org/tests", "main"), "tests"))
                .withProfileId(profileId);
    }

    private static CompositionPlan plan(final Map<String, String> suites, final Map<String, String> stacks) {
        final List<String> components = suites.values().stream().distinct().toList();
        return CompositionPlan.of(components, components, suites, stacks);
    }

    @Test
    @DisplayName("null config, null plan, or empty suiteToComponent returns immediately without error")
    void earlyReturnsOnNullOrEmptyInputs() {
        assertThatCode(() -> ComponentSelectorSyntaxValidator.validate(null, null, null, null, null, null))
                .doesNotThrowAnyException();

        final GradingConfig emptyConfig = new GradingConfig(1, "java21-junit", null, null, List.of(),
                List.of(), Map.of());

        assertThatCode(() -> ComponentSelectorSyntaxValidator.validate(emptyConfig, null, null, null, null, null))
                .doesNotThrowAnyException();
    }

    @Test
    @DisplayName("validates suites with matching syntax and skips suites without component or without select")
    void validatesMatchingSuites() {
        final GradingSelect selectJava = new GradingSelect(List.of("ej4.BasicTest"), null, SelectorSyntax.ANY);
        final GradingSuite suiteJava = new GradingSuite("s1", "S1", BigDecimal.TEN, selectJava,
                ScoringMode.PROPORTIONAL, SuiteVisibility.TESTS);
        final GradingSuite suiteNoSelect = new GradingSuite("s2", "S2", BigDecimal.TEN, null,
                ScoringMode.PROPORTIONAL, SuiteVisibility.TESTS);
        final GradingSuite suiteUnmapped = new GradingSuite("s3", "S3", BigDecimal.TEN, selectJava,
                ScoringMode.PROPORTIONAL, SuiteVisibility.TESTS);

        final GradingConfig config = new GradingConfig(1, "java21-junit", null, null,
                List.of(suiteJava, suiteNoSelect, suiteUnmapped), List.of(), Map.of("s1", "api-a", "s2", "api-a"));
        final CompositionPlan compPlan = plan(Map.of("s1", "api-a", "s2", "api-a"), Map.of());
        final GradingJob compJob = job("java21-junit");
        final ToolSnapshot frozen = ToolSnapshot.of(GradingProfileFixtures.JAVA21_DEFAULT);

        assertThatCode(() -> ComponentSelectorSyntaxValidator.validate(
                config, compPlan, compJob, frozen, Map.of(), catalog))
                .doesNotThrowAnyException();
    }

    @Test
    @DisplayName("throws InvalidGradingConfigurationException when class selector does not match component syntax")
    void throwsWhenClassSelectorDoesNotMatch() {
        final GradingSelect selectWrong = new GradingSelect(List.of("ej4.BasicTest"), null, SelectorSyntax.ANY);
        final GradingSuite suite = new GradingSuite("ui-suite", "UI", BigDecimal.TEN, selectWrong,
                ScoringMode.PROPORTIONAL, SuiteVisibility.TESTS);
        final GradingConfig config = new GradingConfig(1, "node22-vitest", null, null,
                List.of(suite), List.of(), Map.of("ui-suite", "web-ui"));
        final CompositionPlan compPlan = plan(Map.of("ui-suite", "web-ui"), Map.of());
        final GradingJob compJob = job("node22-vitest");
        final ToolSnapshot frozen = ToolSnapshot.of(GradingProfileFixtures.NODE22_VITEST);

        assertThatThrownBy(() -> ComponentSelectorSyntaxValidator.validate(
                config, compPlan, compJob, frozen, Map.of(), catalog))
                .isInstanceOf(InvalidGradingConfigurationException.class)
                .hasMessageContaining("is not a valid Vitest test file");
    }

    @Test
    @DisplayName("throws InvalidGradingConfigurationException when method selector does not match component syntax")
    void throwsWhenMethodSelectorDoesNotMatch() {
        final GradingSelect selectWrongMethod = new GradingSelect(List.of("ej4.BasicTest"),
                List.of("describe > it"), SelectorSyntax.ANY);
        final GradingSuite suite = new GradingSuite("api-suite", "API", BigDecimal.TEN, selectWrongMethod,
                ScoringMode.PROPORTIONAL, SuiteVisibility.TESTS);
        final GradingConfig config = new GradingConfig(1, "java21-junit", null, null,
                List.of(suite), List.of(), Map.of("api-suite", "api-a"));
        final CompositionPlan compPlan = plan(Map.of("api-suite", "api-a"), Map.of("api-a", "spring-boot"));
        final GradingJob compJob = job("java21-junit");
        final ToolSnapshot frozen = ToolSnapshot.of(GradingProfileFixtures.JAVA21_DEFAULT);

        assertThatThrownBy(() -> ComponentSelectorSyntaxValidator.validate(
                config, compPlan, compJob, frozen, Map.of(), catalog))
                .isInstanceOf(InvalidGradingConfigurationException.class)
                .hasMessageContaining("is not a valid Java identifier");
    }

    @Test
    @DisplayName("resolveSyntax branches cover snapshot, stack and profile sources")
    void resolveSyntaxBranches() {
        final CompositionPlan compPlan = plan(Map.of("s1", "api-a", "s2", "web-ui"),
                Map.of("api-a", "spring-boot"));
        final GradingJob compJob = job("java21-junit");
        final ToolSnapshot frozenJava = ToolSnapshot.of(GradingProfileFixtures.JAVA21_DEFAULT);
        final ToolSnapshot snapshotVitest = ToolSnapshot.of(GradingProfileFixtures.NODE22_VITEST);

        // 1. Resolved from componentSnapshots map
        final SelectorSyntax syntaxFromSnapshot = ComponentSelectorSyntaxValidator.resolveSyntax(
                "web-ui", compPlan, compJob, frozenJava, Map.of("web-ui", snapshotVitest), catalog);
        assertThat(syntaxFromSnapshot).isEqualTo(SelectorSyntax.VITEST);

        // 2. ComponentSnapshot with null selectorSyntax falls through
        final ToolSnapshot legacySnapshot = new ToolSnapshot("img", "1.0", BigDecimal.ONE, 10, 10, 10, 10, 10);
        final SelectorSyntax syntaxFromNullSnapshot = ComponentSelectorSyntaxValidator.resolveSyntax(
                "web-ui", compPlan, compJob, frozenJava, Map.of("web-ui", legacySnapshot), catalog);
        assertThat(syntaxFromNullSnapshot).isEqualTo(SelectorSyntax.JAVA);

        // 3. Resolved from declared stack matching job profile with frozen tool
        final CompositionPlan planMatchingJob = plan(Map.of("s1", "api-a"), Map.of("api-a", "java-console"));
        final SelectorSyntax syntaxFromSameProfile = ComponentSelectorSyntaxValidator.resolveSyntax(
                "api-a", planMatchingJob, compJob, frozenJava, Map.of(), catalog);
        assertThat(syntaxFromSameProfile).isEqualTo(SelectorSyntax.JAVA);

        // 4. Resolved from declared stack with different profile via catalog
        final SelectorSyntax syntaxFromDiffProfile = ComponentSelectorSyntaxValidator.resolveSyntax(
                "api-a", compPlan, compJob, frozenJava, Map.of(), catalog);
        assertThat(syntaxFromDiffProfile).isEqualTo(SelectorSyntax.JAVA);

        // 5. Component with unknown stack falls through to frozen tool
        final CompositionPlan planUnknownStack = CompositionPlan.of(List.of("comp-1"), List.of("comp-1"),
                Map.of("s1", "comp-1"), Map.of("comp-1", "unknown-stack-id"));
        final SelectorSyntax syntaxFromUnknown = ComponentSelectorSyntaxValidator.resolveSyntax(
                "comp-1", planUnknownStack, compJob, frozenJava, Map.of(), catalog);
        assertThat(syntaxFromUnknown).isEqualTo(SelectorSyntax.JAVA);

        // 6. Resolved from job profile via catalog when frozen tool is null
        final SelectorSyntax syntaxFromCatalogJob = ComponentSelectorSyntaxValidator.resolveSyntax(
                "web-ui", compPlan, compJob, null, Map.of(), catalog);
        assertThat(syntaxFromCatalogJob).isEqualTo(SelectorSyntax.JAVA);

        // 7. Fallback to SelectorSyntax.JAVA when everything is null
        final SelectorSyntax fallbackSyntax = ComponentSelectorSyntaxValidator.resolveSyntax(
                "web-ui", null, null, null, null, null);
        assertThat(fallbackSyntax).isEqualTo(SelectorSyntax.JAVA);
    }

    @Test
    @DisplayName("validateForJobProfile returns immediately on null config or empty suiteToComponent")
    void validateForJobProfileEarlyReturns() {
        assertThatCode(() -> ComponentSelectorSyntaxValidator.validateForJobProfile(null, null, null, null))
                .doesNotThrowAnyException();

        final GradingConfig emptyConfig = new GradingConfig(1, "java21-junit", null, null, List.of(),
                List.of(), Map.of());
        assertThatCode(() -> ComponentSelectorSyntaxValidator.validateForJobProfile(emptyConfig, null, null, null))
                .doesNotThrowAnyException();
    }

    @Test
    @DisplayName("validateForJobProfile accepts matching syntax and throws on mismatch against job profile")
    void validateForJobProfileChecksAgainstJobSyntax() {
        final GradingSelect selectJava = new GradingSelect(List.of("ej4.BasicTest"), null, SelectorSyntax.ANY);
        final GradingSelect selectVitest = new GradingSelect(List.of("math.test.js"), null, SelectorSyntax.ANY);
        final GradingSuite suite1 = new GradingSuite("s1", "S1", BigDecimal.TEN, selectJava,
                ScoringMode.PROPORTIONAL, SuiteVisibility.TESTS);
        final GradingSuite suite2 = new GradingSuite("s2", "S2", BigDecimal.TEN, selectVitest,
                ScoringMode.PROPORTIONAL, SuiteVisibility.TESTS);

        final GradingConfig configWithJava = new GradingConfig(1, "java21-junit", null, null,
                List.of(suite1), List.of(), Map.of("s1", "api-a"));
        final GradingConfig configWithMixed = new GradingConfig(1, "node22-vitest", null, null,
                List.of(suite1, suite2), List.of(), Map.of("s1", "api-a", "s2", "web-ui"));

        final GradingJob javaJob = job("java21-junit");
        final ToolSnapshot frozenJava = ToolSnapshot.of(GradingProfileFixtures.JAVA21_DEFAULT);
        final GradingJob vitestJob = job("node22-vitest");
        final ToolSnapshot frozenVitest = ToolSnapshot.of(GradingProfileFixtures.NODE22_VITEST);

        // Matching: Java job with Java selector
        assertThatCode(() -> ComponentSelectorSyntaxValidator.validateForJobProfile(
                configWithJava, javaJob, frozenJava, catalog))
                .doesNotThrowAnyException();

        // Mismatch: Vitest job with Java selector in suite1
        assertThatThrownBy(() -> ComponentSelectorSyntaxValidator.validateForJobProfile(
                configWithMixed, vitestJob, frozenVitest, catalog))
                .isInstanceOf(InvalidGradingConfigurationException.class)
                .hasMessageContaining("is not a valid Vitest test file");
    }

    @Test
    @DisplayName("fromJobProfile resolves from frozen snapshot, catalog, or falls back to JAVA")
    void fromJobProfileResolution() {
        final GradingJob vitestJob = job("node22-vitest");
        final ToolSnapshot frozenVitest = ToolSnapshot.of(GradingProfileFixtures.NODE22_VITEST);

        // 1. From frozen tool snapshot
        assertThat(ComponentSelectorSyntaxValidator.fromJobProfile(vitestJob, frozenVitest, catalog))
                .isEqualTo(SelectorSyntax.VITEST);

        // 2. From catalog when frozen tool is null
        assertThat(ComponentSelectorSyntaxValidator.fromJobProfile(vitestJob, null, catalog))
                .isEqualTo(SelectorSyntax.VITEST);

        // 3. Fallback to JAVA when job has null profile or unknown
        assertThat(ComponentSelectorSyntaxValidator.fromJobProfile(job("unknown"), null, catalog))
                .isEqualTo(SelectorSyntax.JAVA);
        assertThat(ComponentSelectorSyntaxValidator.fromJobProfile(null, null, null))
                .isEqualTo(SelectorSyntax.JAVA);
    }
}
