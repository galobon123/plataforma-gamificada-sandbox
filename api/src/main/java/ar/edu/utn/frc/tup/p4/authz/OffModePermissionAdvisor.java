package ar.edu.utn.frc.tup.p4.authz;

import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import org.aopalliance.intercept.MethodInterceptor;
import org.springframework.aop.support.AopUtils;
import org.springframework.aop.support.DefaultPointcutAdvisor;
import org.springframework.aop.support.StaticMethodMatcherPointcut;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.core.annotation.AnnotatedElementUtils;

/**
 * Replaces the starter's advisor so that {@code authz.mode=off} behaves exactly like the pre-adoption
 * {@code @PreAuthorize} routes. The starter denies an identity whose {@code X-User-Id} is not a UUID before it
 * looks at the mode; in {@code off} Sandbox keeps accepting any gateway user id and decides on roles only.
 * The other modes go through the starter's {@link PermissionEvaluator} untouched.
 */
final class OffModePermissionAdvisor extends DefaultPointcutAdvisor {

    /** Serialization identifier. */
    private static final long serialVersionUID = 1L;

    /**
     * Creates the advisor.
     * @param evaluator starter evaluator used outside {@code off} mode
     * @param properties authorization mode and header names
     * @param legacy role policy that mirrors the pre-adoption routes
     */
    OffModePermissionAdvisor(final ObjectProvider<PermissionEvaluator> evaluator,
                             final AuthzProperties properties, final ObjectProvider<LegacyAuthorization> legacy) {
        super(new StaticMethodMatcherPointcut() {
            @Override
            public boolean matches(final Method method, final Class<?> targetClass) {
                return Modifier.isPublic(method.getModifiers())
                        && method.getDeclaringClass() != Object.class && annotation(method, targetClass) != null;
            }
        }, (MethodInterceptor) invocation -> {
            final Class<?> target = AopUtils.getTargetClass(invocation.getThis());
            final RequirePermission rule = annotation(invocation.getMethod(), target);
            final AuthzIdentity identity = AuthzIdentity.current(properties.getHeaders());
            if (properties.getMode() != AuthzProperties.Mode.OFF) {
                evaluator.getObject().require(identity, rule.value(), rule.legacyRoles(), rule.sensitive(),
                        rule.serviceScopes());
            } else if (!identity.excluded() && !legacy.getObject().allowed(identity, rule.legacyRoles())) {
                throw new PermissionDeniedException();
            }
            return invocation.proceed();
        });
        // Same order as the starter's advisor: before the host's method-security advisor.
        setOrder(0);
    }

    private static RequirePermission annotation(final Method method, final Class<?> target) {
        final Method specific = AopUtils.getMostSpecificMethod(method, target);
        RequirePermission found = AnnotatedElementUtils.findMergedAnnotation(specific, RequirePermission.class);
        if (found == null) {
            found = AnnotatedElementUtils.findMergedAnnotation(method, RequirePermission.class);
        }
        return found == null ? AnnotatedElementUtils.findMergedAnnotation(target, RequirePermission.class) : found;
    }
}
