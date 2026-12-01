package ar.edu.utn.frc.tup.p4.security;

/**
 * Common SpEL expressions for role authorization (HU-8.1-T3).
 * Usage: {@code @PreAuthorize(RoleExpressions.REQUIRES_TEACHER)}
 * on the controller method.
 * Service composition (HU-9.3-T1): {@code REQUIRES_TEACHER_OR_SERVICE} joins
 * the teacher check and {@code REQUIRES_SERVICE_SCOPE}, each parenthesized.
 */
public final class RoleExpressions {

    /** Requires the caller to hold a configured teacher role. */
    public static final String REQUIRES_TEACHER = "@roleAccess.isTeacher(authentication)";

    /** Requires the caller to hold a configured admin role. */
    public static final String REQUIRES_ADMIN = "@roleAccess.isAdmin(authentication)";

    /** Teacher or admin, parenthesized so an appended and applies to both. */
    public static final String REQUIRES_TEACHER_OR_ADMIN = "(" + REQUIRES_TEACHER + " or " + REQUIRES_ADMIN + ")";

    /** Requires a service with {@code MS} and the sandbox executions scope. */
    public static final String REQUIRES_SERVICE_SCOPE = "hasRole('MS') and hasAuthority('sandbox.executions.use')";

    /** Requires a gateway-authenticated person; permissions are evaluated by authz-starter. */
    public static final String REQUIRES_USER_IDENTITY = "hasAuthority('IDENTITY_USER')";

    /** A teacher or a service with the sandbox scope, each side parenthesized. */
    public static final String REQUIRES_TEACHER_OR_SERVICE =
            "(" + REQUIRES_TEACHER + ") or (" + REQUIRES_SERVICE_SCOPE + ")";

    /** A teacher, admin, or service with the sandbox scope. */
    public static final String REQUIRES_TEACHER_OR_ADMIN_OR_SERVICE =
            "(" + REQUIRES_TEACHER_OR_ADMIN + ") or (" + REQUIRES_SERVICE_SCOPE + ")";

    private RoleExpressions() {
        // Prevent instantiation of utility class
    }
}
