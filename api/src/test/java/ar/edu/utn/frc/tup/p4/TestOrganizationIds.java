package ar.edu.utn.frc.tup.p4;

import java.util.UUID;

/** Test-only organization identifiers shared by fixtures and organization-scope tests. */
public final class TestOrganizationIds {

    /** Organization used when a fixture needs a valid tenant. */
    public static final UUID ORGANIZATION_ID = UUID.fromString("11111111-1111-4111-8111-111111111111");

    private TestOrganizationIds() {
    }
}
