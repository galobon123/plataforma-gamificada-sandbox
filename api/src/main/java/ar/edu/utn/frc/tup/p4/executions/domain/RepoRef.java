package ar.edu.utn.frc.tup.p4.executions.domain;

import java.util.Objects;

/**
 * A repository pinned to an immutable commit. `repo` is `owner/name`; `sha`
 * is the commit to fetch. Wire format validation lives in HU-1.1.
 *
 * @param repo the repository as `owner/name`
 * @param sha the commit sha
 */
public record RepoRef(String repo, String sha) {

    /** Rejects null or blank components. */
    public RepoRef {
        Objects.requireNonNull(repo, "repo");
        Objects.requireNonNull(sha, "sha");
        if (repo.isBlank()) {
            throw new IllegalArgumentException("repo must not be blank");
        }
        if (sha.isBlank()) {
            throw new IllegalArgumentException("sha must not be blank");
        }
    }
}
