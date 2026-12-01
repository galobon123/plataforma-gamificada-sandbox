package ar.edu.utn.frc.tup.p4.authz;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

class OrganizationIdsTest {

    private static final String VALID = "11111111-1111-4111-8111-111111111111";

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {" ", "   ", "not-a-uuid", "11111111111141118111111111111111",
            "11111111-1111-4111-8111-11111111111", " 11111111-1111-4111-8111-111111111111",
            "11111111-1111-4111-8111-111111111111 ", "g1111111-1111-4111-8111-111111111111"})
    void returnsEmptyForNullBlankOrNonUuid(final String value) {
        assertThat(OrganizationIds.parse(value)).isEmpty();
    }

    @Test
    void parsesAValidLowerCaseUuid() {
        assertThat(OrganizationIds.parse(VALID)).contains(UUID.fromString(VALID));
    }

    @Test
    void parsesAnUpperCaseUuid() {
        final String upper = "AAAAAAAA-BBBB-4CCC-8DDD-EEEEEEEEEEEE";

        assertThat(OrganizationIds.parse(upper)).contains(UUID.fromString(upper));
    }
}
