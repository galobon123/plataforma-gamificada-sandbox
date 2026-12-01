package ar.edu.utn.frc.tup.p4.security;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

import java.util.List;

/**
 * Configured platform role names for teacher and admin
 * authorization (HU-8.1-T3).
 *
 * @param teacher role names identifying teacher principals
 * @param admin role names identifying platform admin principals
 */
@ConfigurationProperties(prefix = "app.security.roles")
public record RoleProperties(
        @DefaultValue("PROFESSOR") List<String> teacher,
        @DefaultValue("ADMIN") List<String> admin) {

    /** Prefix the identity filter already adds to every user role. */
    private static final String ROLE_PREFIX = "ROLE_";

    /** Agent role; a literal because rule R6 bans depending on security.agent. */
    private static final String AGENT_ROLE = "AGENT";

    /** Internal roles reserved for service and agent authorization, in a stable order. */
    private static final List<String> INTERNAL_ROLES = List.of(
            IdentityHeaderAuthenticationFilter.SERVICE_ROLE_SCOPE, AGENT_ROLE);

    /**
     * Validates and creates an immutable copy of the configured roles.
     */
    public RoleProperties {
        teacher = validated("app.security.roles.teacher", teacher);
        admin = validated("app.security.roles.admin", admin);
    }

    private static List<String> validated(final String property, final List<String> names) {
        if (names == null || names.isEmpty()) {
            throw new IllegalArgumentException(property + " must not be empty");
        }
        if (names.stream().anyMatch(name -> name == null || name.isBlank())) {
            throw new IllegalArgumentException(property + " elements must not be blank");
        }
        final List<String> trimmed = names.stream().map(String::trim).toList();
        if (trimmed.stream().anyMatch(name -> name.startsWith(ROLE_PREFIX))) {
            throw new IllegalArgumentException(property + " names must not start with " + ROLE_PREFIX
                    + ", the identity filter already adds it");
        }
        for (final String internalRole : INTERNAL_ROLES) {
            if (trimmed.contains(internalRole)) {
                throw new IllegalArgumentException(property
                        + " names must not collide with internal role " + internalRole);
            }
        }
        return List.copyOf(trimmed);
    }
}
