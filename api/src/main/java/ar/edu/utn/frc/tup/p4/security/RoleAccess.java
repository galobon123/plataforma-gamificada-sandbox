package ar.edu.utn.frc.tup.p4.security;

import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * Evaluates whether an authenticated caller holds a configured teacher
 * or admin role (HU-8.1-T3).
 *
 * <p>A role matches the authority {@code ROLE_<name>} added by the identity
 * filter exclusively to user roles. Service principals never receive role
 * authorities other than {@code ROLE_MS} (issue #299).
 */
@Component("roleAccess")
public final class RoleAccess {

    /** Prefix Spring Security expects on role-based authorities. */
    private static final String ROLE_PREFIX = "ROLE_";

    /** Configured role names. */
    private final RoleProperties roleProperties;

    /**
     * @param properties configured platform role names
     */
    public RoleAccess(final RoleProperties properties) {
        this.roleProperties = properties;
    }

    /**
     * Checks if the caller has any configured teacher role.
     *
     * @param authentication the caller authentication
     * @return true if the caller has a matching teacher role
     */
    public boolean isTeacher(final Authentication authentication) {
        return hasAnyRole(authentication, roleProperties.teacher());
    }

    /**
     * Checks if the caller has any configured admin role.
     *
     * @param authentication the caller authentication
     * @return true if the caller has a matching admin role
     */
    public boolean isAdmin(final Authentication authentication) {
        return hasAnyRole(authentication, roleProperties.admin());
    }

    private boolean hasAnyRole(final Authentication authentication, final List<String> configuredRoles) {
        if (authentication == null || authentication.getAuthorities() == null) {
            return false;
        }
        return authentication.getAuthorities().stream()
                .map(GrantedAuthority::getAuthority)
                .filter(auth -> auth != null && auth.startsWith(ROLE_PREFIX))
                .map(auth -> auth.substring(ROLE_PREFIX.length()))
                .anyMatch(configuredRoles::contains);
    }
}
