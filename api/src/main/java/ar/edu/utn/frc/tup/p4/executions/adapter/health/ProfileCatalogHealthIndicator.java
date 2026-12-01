package ar.edu.utn.frc.tup.p4.executions.adapter.health;

import ar.edu.utn.frc.tup.p4.executions.domain.port.ProfileCatalog;
import org.springframework.boot.health.contributor.AbstractHealthIndicator;
import org.springframework.boot.health.contributor.Health;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Objects;
import java.util.Set;

/**
 * Chequeo de salud del catálogo de perfiles (T-09-02, CA5 de HU-09):
 * vacío o corrupto deja la instancia fuera de readiness, sin tocar la
 * liveness. Defensivo: nunca lanza, reporta DOWN con un motivo.
 */
@Component("profileCatalog")
public final class ProfileCatalogHealthIndicator extends AbstractHealthIndicator {

    /** Motivo cuando el puerto devuelve null. */
    private static final String REASON_NULL = "supportedProfiles devolvió null";

    /** Motivo cuando el catálogo contiene perfiles null. */
    private static final String REASON_NULL_ELEMENTS = "el catálogo contiene perfiles null";

    /** Motivo cuando el catálogo está vacío. */
    private static final String REASON_EMPTY = "el catálogo de perfiles está vacío";

    /** Clave del detalle con el motivo del estado. */
    private static final String DETAIL_REASON = "reason";

    /** Clave del detalle con la cantidad que acusa el motivo: perfiles
     *  válidos en UP y vacío, elementos null en la rama sucia. */
    private static final String DETAIL_COUNT = "count";

    /** Clave del detalle con los ids de perfil. */
    private static final String DETAIL_PROFILES = "profiles";

    /** Clave del detalle que marca si la lista fue truncada. */
    private static final String DETAIL_TRUNCATED = "truncated";

    /** Tope de ids listados en el detalle para no inflar la respuesta. */
    private static final int MAX_DETAIL_PROFILES = 20;

    /** Catálogo cerrado de perfiles a chequear. */
    private final ProfileCatalog catalog;

    /**
     * @param profileCatalog el catálogo de perfiles a chequear
     */
    public ProfileCatalogHealthIndicator(final ProfileCatalog profileCatalog) {
        this.catalog = profileCatalog;
    }

    /**
     * {@inheritDoc}
     */
    @Override
    protected void doHealthCheck(final Health.Builder builder) {
        Set<String> profiles = catalog.supportedProfiles();
        if (profiles == null) {
            builder.down().withDetail(DETAIL_REASON, REASON_NULL).withDetail(DETAIL_COUNT, 0);
            return;
        }
        List<String> nonNullProfiles = profiles.stream().filter(Objects::nonNull).toList();
        int nullProfiles = profiles.size() - nonNullProfiles.size();
        if (nullProfiles > 0) {
            builder.down().withDetail(DETAIL_REASON, REASON_NULL_ELEMENTS)
                    .withDetail(DETAIL_COUNT, nullProfiles);
            return;
        }
        if (nonNullProfiles.isEmpty()) {
            builder.down().withDetail(DETAIL_REASON, REASON_EMPTY).withDetail(DETAIL_COUNT, 0);
            return;
        }
        List<String> sortedProfiles = nonNullProfiles.stream().sorted().toList();
        builder.up()
                .withDetail(DETAIL_COUNT, sortedProfiles.size())
                .withDetail(DETAIL_PROFILES, sortedProfiles.stream().limit(MAX_DETAIL_PROFILES).toList())
                .withDetail(DETAIL_TRUNCATED, sortedProfiles.size() > MAX_DETAIL_PROFILES);
    }
}
