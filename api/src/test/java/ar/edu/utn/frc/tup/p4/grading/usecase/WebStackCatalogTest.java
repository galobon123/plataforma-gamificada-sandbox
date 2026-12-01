package ar.edu.utn.frc.tup.p4.grading.usecase;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ar.edu.utn.frc.tup.p4.grading.domain.composition.WebStack;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class WebStackCatalogTest {

    /** SHA-256 of the contract fixture test-fixtures/fullstack/web-stacks-v1.json. */
    private static final String CONTRACT_SHA256 = "fbd6c74ae50f020eb594489cdc689532b3f13fc00420b84b5a54ab552ea00f7f";

    @Test
    @DisplayName("the embedded copy has the pinned bytes of the contract fixture")
    void embeddedCopyIsPinned() throws Exception {
        try (InputStream in = WebStackCatalog.class.getResourceAsStream(WebStackCatalog.RESOURCE)) {
            assertThat(in).isNotNull();
            assertThat(sha256(in.readAllBytes())).isEqualTo(CONTRACT_SHA256);
        }
    }

    @Test
    @DisplayName("the embedded copy is the same file as the repository fixture when it is reachable")
    void embeddedCopyEqualsRepositoryFixture() throws IOException {
        final Path fixture = Path.of("..", "test-fixtures", "fullstack", "web-stacks-v1.json");
        if (Files.exists(fixture)) {
            try (InputStream in = WebStackCatalog.class.getResourceAsStream(WebStackCatalog.RESOURCE)) {
                assertThat(in.readAllBytes()).isEqualTo(Files.readAllBytes(fixture));
            }
        }
    }

    @Test
    @DisplayName("the contract lists the six backend stacks, the two frontend stacks and the two script console stacks")
    void knowsTheTenStacks() {
        final WebStackCatalog catalog = WebStackCatalog.contract();

        assertThat(catalog.ids()).containsExactlyInAnyOrder("java-console", "csharp-console", "spring-boot",
                "spring-boot-jpa-h2", "aspnet-core", "aspnet-core-efcore-sqlite", "javascript-frontend",
                "typescript-frontend", "javascript-console", "typescript-console");
    }

    @Test
    @DisplayName("a frontend stack is a browser dev server graded by node22-vitest, never a service")
    void frontendStackFields() {
        for (final String id : new String[] {"javascript-frontend", "typescript-frontend"}) {
            final WebStack stack = WebStackCatalog.contract().find(id).orElseThrow();

            assertThat(stack.mode()).as(id).isEqualTo("BROWSER_DEV_SERVER");
            assertThat(stack.gradingProfile()).as(id).isEqualTo("node22-vitest");
            assertThat(stack.isService()).as(id).isFalse();
        }
        assertThat(WebStackCatalog.contract().find("javascript-frontend").orElseThrow().technologyId())
                .isEqualTo("javascript");
        assertThat(WebStackCatalog.contract().find("typescript-frontend").orElseThrow().technologyId())
                .isEqualTo("typescript");
    }

    @Test
    @DisplayName("a stack carries technology, mode and grading profile")
    void stackFields() {
        final WebStack stack = WebStackCatalog.contract().find("aspnet-core").orElseThrow();

        assertThat(stack.technologyId()).isEqualTo("csharp");
        assertThat(stack.gradingProfile()).isEqualTo("dotnet10-mstest");
        assertThat(stack.isService()).isTrue();
        assertThat(WebStackCatalog.contract().find("csharp-console").orElseThrow().isService()).isFalse();
        assertThat(WebStackCatalog.contract().find("spring-boot").orElseThrow().technologyId()).isEqualTo("java");
    }

    @Test
    @DisplayName("an unknown id is not found and there is no fallback")
    void unknownIdIsEmpty() {
        assertThat(WebStackCatalog.contract().find("rails")).isEqualTo(Optional.empty());
        assertThat(WebStackCatalog.contract().find(null)).isEqualTo(Optional.empty());
        assertThat(WebStackCatalog.contract().find("ASPNET-CORE")).isEmpty();
    }

    @Test
    @DisplayName("an unsupported contract version is refused")
    void wrongVersionIsRefused() {
        assertThatThrownBy(() -> WebStackCatalog.parse("{\"contract_version\":2,\"stacks\":[]}"))
                .isInstanceOf(IllegalStateException.class);
    }

    private static String sha256(final byte[] bytes) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
    }
}
