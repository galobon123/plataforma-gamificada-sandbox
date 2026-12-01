package ar.edu.utn.frc.tup.p4.security;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.expression.spel.standard.SpelExpressionParser;
import org.springframework.expression.spel.support.StandardEvaluationContext;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.authority.SimpleGrantedAuthority;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Evaluates the expression constants with a real SpEL parser, the way {@code @PreAuthorize} does,
 * to pin down operator precedence when a constant is concatenated with another condition.
 */
class RoleExpressionsTest {

    private static final RoleAccess ROLE_ACCESS = new RoleAccess(
            new RoleProperties(List.of("PROFESSOR"), List.of("ADMIN")));

    private static final SpelExpressionParser PARSER = new SpelExpressionParser();

    @Test
    @DisplayName("REQUIRES_TEACHER_OR_ADMIN acepta docente y admin y rechaza a un alumno")
    void teacherOrAdminAcceptsBothRolesAndRejectsAStudent() {
        assertThat(evaluate(RoleExpressions.REQUIRES_TEACHER_OR_ADMIN, "ROLE_PROFESSOR")).isTrue();
        assertThat(evaluate(RoleExpressions.REQUIRES_TEACHER_OR_ADMIN, "ROLE_ADMIN")).isTrue();
        assertThat(evaluate(RoleExpressions.REQUIRES_TEACHER_OR_ADMIN, "ROLE_STUDENT")).isFalse();
    }

    @Test
    @DisplayName("Concatenar una condicion con 'and' a REQUIRES_TEACHER_OR_ADMIN la aplica a docente y a admin")
    void andAppendedToTeacherOrAdminAppliesToBothRoles() {
        final String withExtraCondition = RoleExpressions.REQUIRES_TEACHER_OR_ADMIN + " and false";

        assertThat(evaluate(withExtraCondition, "ROLE_PROFESSOR")).isFalse();
        assertThat(evaluate(withExtraCondition, "ROLE_ADMIN")).isFalse();
    }

    @Test
    @DisplayName("Las constantes simples evaluan segun el rol configurado")
    void singleRoleConstantsEvaluateByConfiguredRole() {
        assertThat(evaluate(RoleExpressions.REQUIRES_TEACHER, "ROLE_PROFESSOR")).isTrue();
        assertThat(evaluate(RoleExpressions.REQUIRES_TEACHER, "ROLE_ADMIN")).isFalse();
        assertThat(evaluate(RoleExpressions.REQUIRES_ADMIN, "ROLE_ADMIN")).isTrue();
        assertThat(evaluate(RoleExpressions.REQUIRES_ADMIN, "ROLE_PROFESSOR")).isFalse();
    }

    private static boolean evaluate(final String expression, final String authority) {
        final Authentication authentication = UsernamePasswordAuthenticationToken.authenticated(
                "user", "n/a", List.of(new SimpleGrantedAuthority(authority)));
        final StandardEvaluationContext context = new StandardEvaluationContext();
        context.setBeanResolver((evaluationContext, beanName) -> ROLE_ACCESS);
        return Boolean.TRUE.equals(
                PARSER.parseExpression(expression).getValue(context, new Root(authentication), Boolean.class));
    }

    /** Root object exposing {@code authentication}, as the method security expression root does. */
    public static final class Root {

        private final Authentication authentication;

        Root(final Authentication newAuthentication) {
            this.authentication = newAuthentication;
        }

        public Authentication getAuthentication() {
            return authentication;
        }
    }
}
