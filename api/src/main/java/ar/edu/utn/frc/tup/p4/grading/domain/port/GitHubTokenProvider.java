package ar.edu.utn.frc.tup.p4.grading.domain.port;

import java.util.UUID;

/**
 * Output port for GitHub credentials. Tokens are requested per run and never
 * stored; they must never appear in logs or in the job.
 */
public interface GitHubTokenProvider {

    /**
     * Issues a read-only token for one repository. Implementations that mint a
     * token per repository may require exactly one, non-blank `owner/name`.
     * @param repos `owner/name` list; at least one, none blank
     * @return the token for the requested repository
     * @throws IllegalArgumentException if a repo is blank or the list is not valid
     * @throws TransientDownloadException if the issuer cannot serve it now
     * @throws PermanentDownloadException if the credential is rejected
     */
    String tokenFor(String... repos);

    /**
     * Returns a repository token using the persisted job organization as tenant context.
     * Implementations backed by a service token must fail closed when it is absent.
     *
     * @param organizationId persisted job organization
     * @param repos exactly one repository
     * @return repository-scoped token
     */
    default String tokenFor(final UUID organizationId, final String... repos) {
        return tokenFor(repos);
    }
}
