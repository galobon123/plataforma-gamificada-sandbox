package ar.edu.utn.frc.tup.p4.authz;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import ar.edu.utn.frc.tup.p4.security.RoleProperties;
import ar.edu.utn.frc.tup.p4.shared.errors.ProblemFactory;
import java.lang.reflect.Method;
import java.time.Clock;
import java.util.List;
import org.aopalliance.intercept.MethodInterceptor;
import org.aopalliance.intercept.MethodInvocation;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.aop.Advisor;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.DefaultApplicationArguments;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.assertj.AssertableWebApplicationContext;
import org.springframework.boot.test.context.runner.WebApplicationContextRunner;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

class SandboxAuthzWiringTest {

    private final WebApplicationContextRunner runner = runnerForMode("off");

    private static WebApplicationContextRunner runnerForMode(final String mode) {
        return new WebApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(AuthzAutoConfiguration.class))
                .withUserConfiguration(SandboxAuthzConfiguration.class)
                .withBean(RoleProperties.class, () -> new RoleProperties(List.of("PROFESSOR"), List.of("ADMIN")))
                .withBean(ProblemFactory.class, () -> new ProblemFactory(Clock.systemUTC()))
                .withBean(PermissionSource.class, () -> mock(PermissionSource.class))
                .withPropertyValues("authz.mode=" + mode, "app.client-secret=test-secret");
    }

    @Test
    void startupFailsFastWhenModeIsOnAndClientSecretIsMissing() {
        new WebApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(AuthzAutoConfiguration.class))
                .withUserConfiguration(SandboxAuthzConfiguration.class)
                .withBean(RoleProperties.class, () -> new RoleProperties(List.of("PROFESSOR"), List.of("ADMIN")))
                .withBean(ProblemFactory.class, () -> new ProblemFactory(Clock.systemUTC()))
                .withBean(PermissionSource.class, () -> mock(PermissionSource.class))
                .withPropertyValues("authz.mode=on")
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    final ApplicationRunner startupLog = context.getBean("sandboxAuthzModeLog", ApplicationRunner.class);
                    org.assertj.core.api.Assertions.assertThatThrownBy(
                            () -> startupLog.run(new DefaultApplicationArguments(new String[0])))
                            .isInstanceOf(IllegalStateException.class)
                            .hasMessageContaining("app.client-secret is required");
                });
    }

    private static WebApplicationContextRunner runnerWithoutSecret(final String... properties) {
        return new WebApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(AuthzAutoConfiguration.class))
                .withUserConfiguration(SandboxAuthzConfiguration.class)
                .withBean(RoleProperties.class, () -> new RoleProperties(List.of("PROFESSOR"), List.of("ADMIN")))
                .withBean(ProblemFactory.class, () -> new ProblemFactory(Clock.systemUTC()))
                .withBean(PermissionSource.class, () -> mock(PermissionSource.class))
                .withPropertyValues(properties);
    }

    @Test
    void startupFailsFastWhenPracticalIsEnabledAndClientSecretIsBlankEvenIfAuthzIsOff() {
        runnerWithoutSecret("authz.mode=off", "app.github.practical.enabled=true", "app.client-secret=").run(context -> {
            assertThat(context).hasNotFailed();
            final ApplicationRunner startupLog = context.getBean("sandboxAuthzModeLog", ApplicationRunner.class);
            assertThatThrownBy(() -> startupLog.run(new DefaultApplicationArguments(new String[0])))
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("app.client-secret is required")
                    .hasMessageContaining("app.github.practical.enabled");
        });
    }

    @Test
    void startupSucceedsWhenPracticalIsDisabledAuthzIsOffAndClientSecretIsBlank() {
        runnerWithoutSecret("authz.mode=off", "app.github.practical.enabled=false", "app.client-secret=")
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    final ApplicationRunner startupLog = context.getBean("sandboxAuthzModeLog", ApplicationRunner.class);
                    assertThatCode(() -> startupLog.run(new DefaultApplicationArguments(new String[0])))
                            .doesNotThrowAnyException();
                });
    }

    @Test
    void startupSucceedsWhenPracticalIsEnabledAndClientSecretIsPresent() {
        runnerWithoutSecret("authz.mode=off", "app.github.practical.enabled=true", "app.client-secret=test-secret")
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    final ApplicationRunner startupLog = context.getBean("sandboxAuthzModeLog", ApplicationRunner.class);
                    assertThatCode(() -> startupLog.run(new DefaultApplicationArguments(new String[0])))
                            .doesNotThrowAnyException();
                });
    }

    @Test
    void theStarterAdvisorRemainsActiveForDenyByDefaultServiceAuthorization() {
        runner.run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context).hasSingleBean(LegacyAuthorization.class);
            assertSandboxAdvisorReplacesStarterAdvisor(context);
        });
    }

    @Test
    void outsideOffModeTheAdvisorForwardsTheRuleToTheStarterEvaluatorIncludingServiceScopes() {
        final PermissionEvaluator evaluator = mock(PermissionEvaluator.class);
        runnerForMode("on").withBean(PermissionEvaluator.class, () -> evaluator).run(context -> {
            assertThat(context).hasNotFailed();
            invoke(context, "scoped");
            verify(evaluator).require(any(), eq("sandbox.executions.read"), eq(new String[] {"teacher"}), eq(true),
                    eq(new String[] {"sandbox.executions.use"}));
        });
    }

    @Test
    void inOffModeTheAdvisorKeepsTheLegacyRoleChecksAndSkipsTheStarterEvaluator() {
        final PermissionEvaluator evaluator = mock(PermissionEvaluator.class);
        runnerForMode("off").withBean(PermissionEvaluator.class, () -> evaluator).run(context -> {
            assertThat(context).hasNotFailed();
            assertThatThrownBy(() -> invoke(context, "scoped")).isInstanceOf(PermissionDeniedException.class);
            verifyNoInteractions(evaluator);
        });
    }

    @Test
    void startupLogReportsEffectivePermissionMode() {
        final Logger logger = (Logger) LoggerFactory.getLogger(SandboxAuthzConfiguration.class);
        final Level previousLevel = logger.getLevel();
        logger.setLevel(Level.INFO);
        final ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);

        try {
            runnerForMode("on").run(context -> {
                assertThat(context).hasNotFailed();
                assertSandboxAdvisorReplacesStarterAdvisor(context);
                final ApplicationRunner startupLog = context.getBean("sandboxAuthzModeLog", ApplicationRunner.class);
                assertThatCode(() -> startupLog.run(new DefaultApplicationArguments(new String[0])))
                        .doesNotThrowAnyException();
            });

            assertThat(appender.list).singleElement().satisfies(event -> {
                assertThat(event.getLevel()).isEqualTo(Level.INFO);
                assertThat(event.getFormattedMessage()).isEqualTo("Effective authz mode: ON");
            });
        } finally {
            logger.detachAppender(appender);
            logger.setLevel(previousLevel);
        }
    }

    /** The starter advisor is final, so the Sandbox advisor replaces it under the starter's bean name. */
    private static void assertSandboxAdvisorReplacesStarterAdvisor(final AssertableWebApplicationContext context) {
        assertThat(context).doesNotHaveBean(PermissionAdvisor.class);
        assertThat(context).getBeans(Advisor.class).containsOnlyKeys("authzPermissionAdvisor");
        assertThat(context.getBean("authzPermissionAdvisor")).isInstanceOf(OffModePermissionAdvisor.class);
    }

    private static void invoke(final AssertableWebApplicationContext context, final String methodName)
            throws Throwable {
        final Method method = Fixture.class.getDeclaredMethod(methodName);
        final MethodInvocation invocation = mock(MethodInvocation.class);
        when(invocation.getThis()).thenReturn(new Fixture());
        when(invocation.getMethod()).thenReturn(method);
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(new MockHttpServletRequest()));
        try {
            ((MethodInterceptor) ((Advisor) context.getBean("authzPermissionAdvisor")).getAdvice())
                    .invoke(invocation);
        } finally {
            RequestContextHolder.resetRequestAttributes();
        }
    }

    /** Annotated target used to drive the advisor. */
    static class Fixture {
        @RequirePermission(value = "sandbox.executions.read", legacyRoles = "teacher", sensitive = true,
                serviceScopes = "sandbox.executions.use")
        public void scoped() {
            // body irrelevant: only the annotation is read
        }
    }
}
