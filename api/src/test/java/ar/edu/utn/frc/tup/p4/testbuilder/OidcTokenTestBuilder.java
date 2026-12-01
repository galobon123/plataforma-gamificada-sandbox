package ar.edu.utn.frc.tup.p4.testbuilder;

import ar.edu.utn.frc.tup.p4.security.agent.oidc.OidcToken;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.HashMap;
import java.util.Map;

/**
 * Fluent builder for creating {@link OidcToken} instances for security assertions.
 */
public final class OidcTokenTestBuilder {

    /** Default subject claim. */
    private static final String DEFAULT_SUB =
            "repo:utn-tpi-p4/tpi-sandbox-tests:ref:refs/heads/main";

    /** Default repository claim. */
    private static final String DEFAULT_REPO = "utn-tpi-p4/tpi-sandbox-tests";

    /** Default ref claim. */
    private static final String DEFAULT_REF = "refs/heads/main";

    /** Default job workflow ref claim. */
    private static final String DEFAULT_WORKFLOW_REF =
            "utn-tpi-p4/tpi-sandbox-tests/.github/workflows/grade.yml@refs/heads/main";

    /** Default run id. */
    private static final String DEFAULT_RUN_ID = "987654321";

    /** Default run attempt. */
    private static final String DEFAULT_RUN_ATTEMPT = "1";

    /** Default actor. */
    private static final String DEFAULT_ACTOR = "github-actions[bot]";

    private String subject = DEFAULT_SUB;
    private String repository = DEFAULT_REPO;
    private String ref = DEFAULT_REF;
    private String jobWorkflowRef = DEFAULT_WORKFLOW_REF;
    private String runId = DEFAULT_RUN_ID;
    private String runAttempt = DEFAULT_RUN_ATTEMPT;
    private String actor = DEFAULT_ACTOR;
    private Instant issuedAt = Instant.now().minus(1, ChronoUnit.MINUTES);
    private Instant expiresAt = Instant.now().plus(15, ChronoUnit.MINUTES);
    private final Map<String, Object> claims = new HashMap<>();

    private OidcTokenTestBuilder() {
        claims.put("aud", "sandbox-grader");
        claims.put("repository_id", "12345");
        claims.put("repository_owner_id", "67890");
    }

    /**
     * Entrypoint for builder with valid GitHub Actions OIDC claims.
     * @return a new builder
     */
    public static OidcTokenTestBuilder anOidcToken() {
        return new OidcTokenTestBuilder();
    }

    /**
     * Preset for an expired token.
     * @return builder with past expiration
     */
    public static OidcTokenTestBuilder anExpiredToken() {
        final OidcTokenTestBuilder builder = new OidcTokenTestBuilder();
        builder.issuedAt = Instant.now().minus(30, ChronoUnit.MINUTES);
        builder.expiresAt = Instant.now().minus(15, ChronoUnit.MINUTES);
        return builder;
    }

    /**
     * Overrides run id and attempt claims.
     * @param id run id
     * @param attempt run attempt
     * @return this builder
     */
    public OidcTokenTestBuilder withRun(final String id, final String attempt) {
        this.runId = id;
        this.runAttempt = attempt;
        return this;
    }

    /**
     * Overrides repository claim.
     * @param repo repository name
     * @return this builder
     */
    public OidcTokenTestBuilder withRepository(final String repo) {
        this.repository = repo;
        return this;
    }

    /**
     * Overrides subject claim.
     * @param sub subject claim
     * @return this builder
     */
    public OidcTokenTestBuilder withSubject(final String sub) {
        this.subject = sub;
        return this;
    }

    /**
     * Adds an extra claim.
     * @param key claim name
     * @param value claim value
     * @return this builder
     */
    public OidcTokenTestBuilder withClaim(final String key, final Object value) {
        this.claims.put(key, value);
        return this;
    }

    /**
     * Builds the immutable {@link OidcToken}.
     * @return configured OIDC token
     */
    public OidcToken build() {
        return new OidcToken(subject, repository, ref, jobWorkflowRef, runId, runAttempt,
                actor, expiresAt, issuedAt, Map.copyOf(claims));
    }
}
