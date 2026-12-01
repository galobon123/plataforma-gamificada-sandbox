package ar.edu.utn.frc.tup.p4.security;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.authority.SimpleGrantedAuthority;

import java.util.Arrays;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class RoleAccessTest {

    private final RoleProperties defaultProperties = new RoleProperties(
            List.of("PROFESSOR"),
            List.of("ADMIN"));

    private final RoleAccess roleAccess = new RoleAccess(defaultProperties);

    @Test
    @DisplayName("ROLE_PROFESSOR es teacher y no es admin")
    void roleProfessorIsTeacherAndNotAdmin() {
        final Authentication auth = tokenWithAuthorities("ROLE_PROFESSOR");
        assertThat(roleAccess.isTeacher(auth)).isTrue();
        assertThat(roleAccess.isAdmin(auth)).isFalse();
    }

    @Test
    @DisplayName("ROLE_ADMIN es admin y no es teacher")
    void roleAdminIsAdminAndNotTeacher() {
        final Authentication auth = tokenWithAuthorities("ROLE_ADMIN");
        assertThat(roleAccess.isAdmin(auth)).isTrue();
        assertThat(roleAccess.isTeacher(auth)).isFalse();
    }

    @Test
    @DisplayName("ROLE_STUDENT no es teacher ni admin")
    void roleStudentIsNeitherTeacherNorAdmin() {
        final Authentication auth = tokenWithAuthorities("ROLE_STUDENT");
        assertThat(roleAccess.isTeacher(auth)).isFalse();
        assertThat(roleAccess.isAdmin(auth)).isFalse();
    }

    @Test
    @DisplayName("ROLE_MS no es teacher ni admin")
    void roleMsIsNeitherTeacherNorAdmin() {
        final Authentication auth = tokenWithAuthorities("ROLE_MS");
        assertThat(roleAccess.isTeacher(auth)).isFalse();
        assertThat(roleAccess.isAdmin(auth)).isFalse();
    }

    @Test
    @DisplayName("Authentication nula o sin authorities devuelve false para ambos")
    void nullOrEmptyAuthenticationGivesFalse() {
        assertThat(roleAccess.isTeacher(null)).isFalse();
        assertThat(roleAccess.isAdmin(null)).isFalse();

        final Authentication emptyAuth = UsernamePasswordAuthenticationToken.authenticated(
                "user", null, List.of());
        assertThat(roleAccess.isTeacher(emptyAuth)).isFalse();
        assertThat(roleAccess.isAdmin(emptyAuth)).isFalse();
    }

    @Test
    @DisplayName("Un nombre configurado cambia el resultado (JTP)")
    void configuredRoleNameChangesResult() {
        final RoleProperties customProperties = new RoleProperties(
                List.of("PROFESSOR", "JTP"),
                List.of("ADMIN"));
        final RoleAccess customAccess = new RoleAccess(customProperties);

        final Authentication auth = tokenWithAuthorities("ROLE_JTP");
        assertThat(customAccess.isTeacher(auth)).isTrue();
        assertThat(customAccess.isAdmin(auth)).isFalse();

        assertThat(roleAccess.isTeacher(auth)).isFalse();
    }

    private static Authentication tokenWithAuthorities(final String... authorities) {
        final List<SimpleGrantedAuthority> grantedAuthorities = Arrays.stream(authorities)
                .map(SimpleGrantedAuthority::new)
                .toList();
        return UsernamePasswordAuthenticationToken.authenticated("user", null, grantedAuthorities);
    }
}
