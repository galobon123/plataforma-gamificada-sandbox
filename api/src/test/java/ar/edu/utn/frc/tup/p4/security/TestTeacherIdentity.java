package ar.edu.utn.frc.tup.p4.security;

import ar.edu.utn.frc.tup.p4.TestOrganizationIds;

import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/**
 * Identity headers of a gateway user holding the teacher role configured in
 * the test {@code app.security.roles.teacher} (HU-8.1-T3).
 */
public final class TestTeacherIdentity {

    /** Teacher role name of the test configuration. */
    public static final String TEACHER_ROLE = "PROFESSOR";
    /** Valid UUID required by the permission identity contract. */
    public static final String USER_ID = "11111111-1111-4111-8111-111111111111";

    private TestTeacherIdentity() {
    }

    /**
     * @param builder the request to decorate
     * @return the same request with a teacher user identity
     */
    public static MockHttpServletRequestBuilder withTeacherIdentity(final MockHttpServletRequestBuilder builder) {
        return withUserRoles(builder, TEACHER_ROLE);
    }

    /**
     * @param builder the request to decorate
     * @param roles the comma separated {@code X-User-Roles} value
     * @return the same request with a user identity holding those roles
     */
    public static MockHttpServletRequestBuilder withUserRoles(final MockHttpServletRequestBuilder builder,
                                                              final String roles) {
        return builder
                .header("X-Principal-Type", "user")
                .header("X-User-Id", USER_ID)
                .header("X-Organization-Id", TestOrganizationIds.ORGANIZATION_ID.toString())
                .header("X-User-Roles", roles);
    }
}
