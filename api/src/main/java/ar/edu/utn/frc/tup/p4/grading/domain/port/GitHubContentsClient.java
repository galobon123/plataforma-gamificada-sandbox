package ar.edu.utn.frc.tup.p4.grading.domain.port;

import ar.edu.utn.frc.tup.p4.executions.domain.RepoRef;
import java.util.UUID;

/**
 * Output port to GitHub for fetching repository contents. The coordinator
 * downloads the student source and the tests before dispatching the CI.
 */
public interface GitHubContentsClient {

    /**
     * Downloads the tarball of a repository at a commit.
     *
     * @param ref the repository and commit to fetch
     * @return the tarball bytes
     * @throws TransientDownloadException if GitHub cannot serve it now
     * @throws PermanentDownloadException if retrying will not help
     */
    byte[] fetchTarball(RepoRef ref);

    /** Downloads a repository using the persisted owning organization for the service credential.
     * @param ref the repository and commit to fetch
     * @param organizationId persisted job organization
     * @return the tarball bytes
     */
    default byte[] fetchTarball(final RepoRef ref, final UUID organizationId) {
        return fetchTarball(ref);
    }
}
