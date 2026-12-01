package ar.edu.utn.frc.tup.p4.executions.adapter.health;

import ar.edu.utn.frc.tup.p4.executions.domain.port.ProfileCatalog;
import org.junit.jupiter.api.Test;
import org.springframework.boot.health.contributor.Health;
import org.springframework.boot.health.contributor.Status;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Unit tests del indicador T-09-02 (CA5): cada violación del contrato
 * del catálogo produce DOWN con un motivo, sin lanzar nada hacia
 * arriba. Los casos de null y elementos null usan sets "sucios"
 * porque un {@code Set.of} no los permite.
 */
class ProfileCatalogHealthIndicatorTest {

    @Test
    void upWhenTheCatalogHasProfiles() {
        ProfileCatalogHealthIndicator indicator = new ProfileCatalogHealthIndicator(
                new CatalogStub(Set.of("java21-junit", "java21-pmd", "java21-checkstyle")));

        Health health = indicator.health();

        assertThat(health.getStatus()).isEqualTo(Status.UP);
        assertThat(health.getDetails()).containsEntry("count", 3);
        assertThat(health.getDetails()).containsEntry("truncated", false);
        assertThat(health.getDetails().get("profiles"))
                .isEqualTo(List.of("java21-checkstyle", "java21-junit", "java21-pmd"));
    }

    @Test
    void downWhenTheCatalogIsEmpty() {
        ProfileCatalogHealthIndicator indicator =
                new ProfileCatalogHealthIndicator(new CatalogStub(Set.of()));

        Health health = indicator.health();

        assertThat(health.getStatus()).isEqualTo(Status.DOWN);
        assertThat(health.getDetails()).containsEntry("reason", "el catálogo de perfiles está vacío");
        assertThat(health.getDetails()).containsEntry("count", 0);
    }

    @Test
    void downWhenTheCatalogReturnsNull() {
        ProfileCatalogHealthIndicator indicator =
                new ProfileCatalogHealthIndicator(new CatalogStub(null));

        Health health = indicator.health();

        assertThat(health.getStatus()).isEqualTo(Status.DOWN);
        assertThat(health.getDetails()).containsEntry("reason", "supportedProfiles devolvió null");
        assertThat(health.getDetails()).containsEntry("count", 0);
    }

    @Test
    void downWhenTheCatalogContainsNullProfiles() {
        Set<String> withNull = new HashSet<>();
        withNull.add("java21-junit");
        withNull.add("java21-pmd");
        withNull.add(null);
        ProfileCatalogHealthIndicator indicator = new ProfileCatalogHealthIndicator(new CatalogStub(withNull));

        Health health = indicator.health();

        // Con 2 válidos + 1 null, count denuncia los elementos sucios (1),
        // no los sobrevivientes (2): el detail debe acusar lo mismo que el
        // motivo (review de Lantieri, PR #45).
        assertThat(health.getStatus()).isEqualTo(Status.DOWN);
        assertThat(health.getDetails()).containsEntry("reason", "el catálogo contiene perfiles null");
        assertThat(health.getDetails()).containsEntry("count", 1);
    }

    @Test
    void downWhenTheCatalogThrows() {
        ProfileCatalogHealthIndicator indicator =
                new ProfileCatalogHealthIndicator(new ThrowingCatalog());

        Health health = indicator.health();

        // AbstractHealthIndicator atrapa la excepción y reporta DOWN.
        assertThat(health.getStatus()).isEqualTo(Status.DOWN);
        assertThat(health.getDetails()).containsKey("error");
    }

    @Test
    void upWithTruncatedProfilesWhenTheCatalogIsLarge() {
        Set<String> large = IntStream.rangeClosed(1, 25)
                .mapToObj(i -> "java21-profile-" + i)
                .collect(Collectors.toSet());
        ProfileCatalogHealthIndicator indicator = new ProfileCatalogHealthIndicator(new CatalogStub(large));

        Health health = indicator.health();

        assertThat(health.getStatus()).isEqualTo(Status.UP);
        assertThat(health.getDetails()).containsEntry("count", 25);
        assertThat(health.getDetails()).containsEntry("truncated", true);
        assertThat((List<?>) health.getDetails().get("profiles")).hasSize(20);
    }

    /** Stub configurable del catálogo: devuelve el set tal cual. */
    private record CatalogStub(Set<String> profiles) implements ProfileCatalog {

        @Override
        public boolean supports(String profileId) {
            return profiles != null && profiles.contains(profileId);
        }

        @Override
        public Set<String> supportedProfiles() {
            return profiles;
        }
    }

    /** Stub que rompe: el chequeo nunca debe lanzar hacia arriba. */
    private static final class ThrowingCatalog implements ProfileCatalog {

        @Override
        public boolean supports(String profileId) {
            throw new IllegalStateException("catálogo roto");
        }

        @Override
        public Set<String> supportedProfiles() {
            throw new IllegalStateException("catálogo roto");
        }
    }
}
