package ar.edu.utn.frc.tup.p4.executions.domain;

import java.util.Objects;

/**
 * The Practical publication an execution grades, as Practical names it: the stable {@code publication_id} of the
 * freeze and its SHA-256 {@code publication_revision}. Stored with the job for audit; legacy and v1 requests carry
 * none.
 *
 * @param publicationId lowercase UUID of the publication
 * @param publicationRevision 64 lowercase hex characters
 */
public record PublicationIdentity(String publicationId, String publicationRevision) {

    /** Practical's {@code publication_id}: a lowercase UUID. */
    public static final String ID_PATTERN = "^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$";

    /** Practical's {@code publication_revision}: a SHA-256 in lowercase hex. */
    public static final String REVISION_PATTERN = "^[0-9a-f]{64}$";

    /** Length of {@code publication_id} (V51). */
    public static final int ID_LENGTH = 36;

    /** Length of {@code publication_revision} (V51). */
    public static final int REVISION_LENGTH = 64;

    /**
     * Rejects a missing or malformed half: an identity is always the publication and its revision.
     */
    public PublicationIdentity {
        Objects.requireNonNull(publicationId, "publicationId");
        Objects.requireNonNull(publicationRevision, "publicationRevision");
        if (!publicationId.matches(ID_PATTERN)) {
            throw new IllegalArgumentException("publication_id must be a lowercase UUID");
        }
        if (!publicationRevision.matches(REVISION_PATTERN)) {
            throw new IllegalArgumentException("publication_revision must be 64 lowercase hex characters");
        }
    }
}
