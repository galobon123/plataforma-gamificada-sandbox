package ar.edu.utn.frc.tup.p4.grading.adapter.persistence;

import java.time.Clock;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Unit tests for {@link GradingProfileCatalogAdapter#supports} and
 * {@link GradingProfileCatalogAdapter#supportedProfiles}: they read ids and the
 * {@code active} flag without loading or parsing the full profile rows (issue #483, O4-012).
 */
class GradingProfileCatalogAdapterLightQueryTest {

    private final GradingProfileRepository repository = mock(GradingProfileRepository.class);
    private final GradingProfileCatalogAdapter adapter =
            new GradingProfileCatalogAdapter(repository, Clock.systemUTC());

    @Test
    void supportsAsksTheRepositoryForAnActiveRowWithoutLoadingIt() {
        when(repository.existsByIdAndActiveTrue("java21-junit")).thenReturn(true);

        assertThat(adapter.supports("java21-junit")).isTrue();
        verify(repository, never()).findById("java21-junit");
    }

    @Test
    void supportsIsFalseWhenNoActiveRowMatches() {
        when(repository.existsByIdAndActiveTrue("retired")).thenReturn(false);

        assertThat(adapter.supports("retired")).isFalse();
    }

    @Test
    void supportedProfilesProjectsOnlyTheActiveIds() {
        when(repository.findActiveIds()).thenReturn(List.of("java21-junit", "java21-pmd"));

        assertThat(adapter.supportedProfiles()).isEqualTo(Set.of("java21-junit", "java21-pmd"));
        verify(repository, never()).findByActiveTrueOrderByIdAsc();
    }
}
