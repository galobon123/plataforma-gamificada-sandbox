package ar.edu.utn.frc.tup.p4.authz;

import java.util.Optional;
import java.util.UUID;
import java.util.regex.Pattern;

/** Parses organization identifiers received from gateway headers and events. */
final class OrganizationIds {

    /** Canonical textual UUID, case-insensitive. */
    private static final Pattern UUID_PATTERN =
            Pattern.compile("[0-9a-fA-F]{8}(-[0-9a-fA-F]{4}){3}-[0-9a-fA-F]{12}");

    private OrganizationIds() {
    }

    /**
     * Parses a canonical UUID text.
     *
     * @param value raw header or payload value
     * @return the organization id, or empty when the value is null, blank or not a canonical UUID
     */
    static Optional<UUID> parse(final String value) {
        if (value == null || !UUID_PATTERN.matcher(value).matches()) {
            return Optional.empty();
        }
        return Optional.of(UUID.fromString(value));
    }
}
