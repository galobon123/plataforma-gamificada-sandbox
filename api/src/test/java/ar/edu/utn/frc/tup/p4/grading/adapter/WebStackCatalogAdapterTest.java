package ar.edu.utn.frc.tup.p4.grading.adapter;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class WebStackCatalogAdapterTest {

    private final WebStackCatalogAdapter adapter = new WebStackCatalogAdapter();

    @Test
    @DisplayName("the ten ids of the embedded contract are known")
    void tenStacksAreKnown() {
        for (final String id : new String[] {"java-console", "csharp-console", "spring-boot", "aspnet-core",
            "spring-boot-jpa-h2", "aspnet-core-efcore-sqlite", "javascript-frontend", "typescript-frontend",
            "javascript-console", "typescript-console"}) {
            assertThat(adapter.isKnown(id)).as(id).isTrue();
        }
    }

    @Test
    @DisplayName("anything else is unknown, including near misses and null")
    void everythingElseIsUnknown() {
        for (final String id : new String[] {"rails", "ASPNET-CORE", "aspnet-core ", "", null}) {
            assertThat(adapter.isKnown(id)).as(String.valueOf(id)).isFalse();
        }
    }
}
