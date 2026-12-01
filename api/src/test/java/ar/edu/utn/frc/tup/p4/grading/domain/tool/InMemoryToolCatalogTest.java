package ar.edu.utn.frc.tup.p4.grading.domain.tool;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class InMemoryToolCatalogTest {

    private static final PredefinedTool PMD = new PredefinedTool(
            "pmd", "2.0.0", "Clases sobrecargadas", "Descripción",
            List.of("java"), List.of());

    @Test
    @DisplayName("InMemoryToolCatalog rejects null in constructor")
    void rejectsNullList() {
        assertThatThrownBy(() -> new InMemoryToolCatalog(null))
                .isInstanceOf(NullPointerException.class);
    }

    @Test
    @DisplayName("findAll returns unmodifiable view of configured tools")
    void findAllReturnsTools() {
        final List<PredefinedTool> list = new ArrayList<>(List.of(PMD));
        final InMemoryToolCatalog catalog = new InMemoryToolCatalog(list);

        assertThat(catalog.findAll()).containsExactly(PMD);

        list.clear();
        assertThat(catalog.findAll()).containsExactly(PMD);

        assertThatThrownBy(() -> catalog.findAll().clear())
                .isInstanceOf(UnsupportedOperationException.class);
    }

    @Test
    @DisplayName("findById finds tool by id case-insensitively")
    void findByIdFindsTool() {
        final InMemoryToolCatalog catalog = new InMemoryToolCatalog(List.of(PMD));

        assertThat(catalog.findById("pmd")).contains(PMD);
        assertThat(catalog.findById("PMD")).contains(PMD);
        assertThat(catalog.findById("Pmd")).contains(PMD);
    }

    @Test
    @DisplayName("findById returns empty Optional for non-existent, null or blank id")
    void findByIdReturnsEmpty() {
        final InMemoryToolCatalog catalog = new InMemoryToolCatalog(List.of(PMD));

        assertThat(catalog.findById("checkstyle")).isEmpty();
        assertThat(catalog.findById(null)).isEmpty();
        assertThat(catalog.findById("   ")).isEmpty();
    }
}
