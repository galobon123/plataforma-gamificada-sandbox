package ar.edu.utn.frc.tup.p4.security;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class RolePropertiesTest {

    @Configuration(proxyBeanMethods = false)
    @EnableConfigurationProperties(RoleProperties.class)
    static class TestConfig {
    }

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withUserConfiguration(TestConfig.class);

    @Test
    @DisplayName("Sin propiedades configuradas asigna los roles por defecto PROFESSOR y ADMIN")
    void noPropertiesGivesDefaultRoles() {
        runner.run(context -> {
            assertThat(context).hasNotFailed();
            final RoleProperties properties = context.getBean(RoleProperties.class);
            assertThat(properties.teacher()).containsExactly("PROFESSOR");
            assertThat(properties.admin()).containsExactly("ADMIN");
        });
    }

    @Test
    @DisplayName("app.security.roles.teacher con valores separados por coma enlaza los nombres recortando espacios")
    void customTeacherPropertyBindsTrimmedNames() {
        runner.withPropertyValues("app.security.roles.teacher=PROFESSOR, JTP")
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    final RoleProperties properties = context.getBean(RoleProperties.class);
                    assertThat(properties.teacher()).containsExactly("PROFESSOR", "JTP");
                    assertThat(properties.admin()).containsExactly("ADMIN");
                });
    }

    @Test
    @DisplayName("Lista de teacher vacía falla al arrancar nombrando la propiedad")
    void emptyTeacherListFailsStartupNamingProperty() {
        runner.withPropertyValues("app.security.roles.teacher=")
                .run(context -> {
                    assertThat(context).hasFailed();
                    assertThat(context.getStartupFailure())
                            .hasRootCauseInstanceOf(IllegalArgumentException.class)
                            .rootCause()
                            .hasMessageContaining("app.security.roles.teacher");
                });
    }

    @Test
    @DisplayName("Elemento de teacher en blanco falla al arrancar nombrando la propiedad")
    void blankTeacherElementFailsStartupNamingProperty() {
        runner.withPropertyValues("app.security.roles.teacher=PROFESSOR,   ")
                .run(context -> {
                    assertThat(context).hasFailed();
                    assertThat(context.getStartupFailure())
                            .hasRootCauseInstanceOf(IllegalArgumentException.class)
                            .rootCause()
                            .hasMessageContaining("app.security.roles.teacher");
                });
    }

    @Test
    @DisplayName("Lista de admin vacía falla al arrancar nombrando la propiedad")
    void emptyAdminListFailsStartupNamingProperty() {
        runner.withPropertyValues("app.security.roles.admin=")
                .run(context -> {
                    assertThat(context).hasFailed();
                    assertThat(context.getStartupFailure())
                            .hasRootCauseInstanceOf(IllegalArgumentException.class)
                            .rootCause()
                            .hasMessageContaining("app.security.roles.admin");
                });
    }

    @Test
    @DisplayName("Elemento de admin en blanco falla al arrancar nombrando la propiedad")
    void blankAdminElementFailsStartupNamingProperty() {
        runner.withPropertyValues("app.security.roles.admin=   ")
                .run(context -> {
                    assertThat(context).hasFailed();
                    assertThat(context.getStartupFailure())
                            .hasRootCauseInstanceOf(IllegalArgumentException.class)
                            .rootCause()
                            .hasMessageContaining("app.security.roles.admin");
                });
    }

    @Test
    @DisplayName("Un nombre de teacher con prefijo ROLE_ falla al arrancar nombrando la propiedad")
    void prefixedTeacherNameFailsStartupNamingProperty() {
        runner.withPropertyValues("app.security.roles.teacher=ROLE_PROFESSOR")
                .run(context -> {
                    assertThat(context).hasFailed();
                    assertThat(context.getStartupFailure())
                            .hasRootCauseInstanceOf(IllegalArgumentException.class)
                            .rootCause()
                            .hasMessageContaining("app.security.roles.teacher")
                            .hasMessageContaining("ROLE_");
                });
    }

    @Test
    @DisplayName("Un nombre de admin con prefijo ROLE_ falla al arrancar nombrando la propiedad")
    void prefixedAdminNameFailsStartupNamingProperty() {
        runner.withPropertyValues("app.security.roles.admin=ADMIN,ROLE_ADMIN")
                .run(context -> {
                    assertThat(context).hasFailed();
                    assertThat(context.getStartupFailure())
                            .hasRootCauseInstanceOf(IllegalArgumentException.class)
                            .rootCause()
                            .hasMessageContaining("app.security.roles.admin")
                            .hasMessageContaining("ROLE_");
                });
    }

    @Test
    @DisplayName("Un nombre de teacher que colisiona con un rol interno (MS) falla al arrancar nombrando la propiedad y el rol")
    void internalRoleInTeacherFailsStartupNamingPropertyAndRole() {
        runner.withPropertyValues("app.security.roles.teacher=PROFESSOR,MS")
                .run(context -> {
                    assertThat(context).hasFailed();
                    assertThat(context.getStartupFailure())
                            .hasRootCauseInstanceOf(IllegalArgumentException.class)
                            .rootCause()
                            .hasMessageContaining("app.security.roles.teacher")
                            .hasMessageContaining("MS");
                });
    }

    @Test
    @DisplayName("Un nombre de admin que colisiona con un rol interno (AGENT) falla al arrancar nombrando la propiedad y el rol")
    void internalRoleInAdminFailsStartupNamingPropertyAndRole() {
        runner.withPropertyValues("app.security.roles.admin=ADMIN,AGENT")
                .run(context -> {
                    assertThat(context).hasFailed();
                    assertThat(context.getStartupFailure())
                            .hasRootCauseInstanceOf(IllegalArgumentException.class)
                            .rootCause()
                            .hasMessageContaining("app.security.roles.admin")
                            .hasMessageContaining("AGENT");
                });
    }

    @Test
    @DisplayName("Un rol presente a la vez en teacher y admin se acepta: es la vía explícita para que un admin autore")
    void sameRoleInTeacherAndAdminListsIsAccepted() {
        runner.withPropertyValues(
                "app.security.roles.teacher=PROFESSOR,ADMIN",
                "app.security.roles.admin=ADMIN")
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    final RoleProperties roles = context.getBean(RoleProperties.class);
                    assertThat(roles.teacher()).containsExactly("PROFESSOR", "ADMIN");
                    assertThat(roles.admin()).containsExactly("ADMIN");
                });
    }

    @Test
    @DisplayName("Las listas devueltas son inmutables")
    void listsAreImmutable() {
        runner.run(context -> {
            assertThat(context).hasNotFailed();
            final RoleProperties properties = context.getBean(RoleProperties.class);
            assertThatThrownBy(() -> properties.teacher().add("OTHER"))
                    .isInstanceOf(UnsupportedOperationException.class);
            assertThatThrownBy(() -> properties.admin().add("OTHER"))
                    .isInstanceOf(UnsupportedOperationException.class);
        });
    }
}
