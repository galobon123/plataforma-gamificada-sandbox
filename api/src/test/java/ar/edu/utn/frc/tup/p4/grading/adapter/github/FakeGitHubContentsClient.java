package ar.edu.utn.frc.tup.p4.grading.adapter.github;

import ar.edu.utn.frc.tup.p4.executions.domain.RepoRef;
import ar.edu.utn.frc.tup.p4.grading.domain.port.GitHubContentsClient;
import ar.edu.utn.frc.tup.p4.grading.domain.port.PermanentDownloadException;
import ar.edu.utn.frc.tup.p4.grading.domain.port.TarballTooLargeDownloadException;
import ar.edu.utn.frc.tup.p4.grading.domain.port.TransientDownloadException;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;

/**
 * In-memory GitHub for tests. Content is deterministic by ref; each call counts
 * as one download and returns a defensive copy.
 */
public class FakeGitHubContentsClient implements GitHubContentsClient {

    /** How the next fetches behave. */
    public enum Mode {
        /** Fetches return a tarball. */
        SUCCESS,
        /** Fetches fail with a transient failure. */
        TRANSIENT_FAILURE,
        /** Fetches fail with a permanent failure. */
        PERMANENT_FAILURE,
        /** Fetches fail because the tarball exceeds the size limit. */
        TOO_LARGE,
        /** Fetches fail because the request itself is invalid. */
        INVALID_REQUEST,
        /** Fetches fail with an unexpected runtime failure. */
        UNEXPECTED_FAILURE,
        /** Fetches fail as a rate limit carrying a server-suggested wait. */
        RETRY_AFTER
    }

    private final Map<RepoRef, byte[]> tarballs = new HashMap<>();
    private Mode mode = Mode.SUCCESS;
    private int downloads;

    /**
     * Changes how the next fetches behave.
     *
     * @param newMode the new mode
     */
    public void setMode(final Mode newMode) {
        this.mode = newMode;
    }

    @Override
    public byte[] fetchTarball(final RepoRef ref) {
        if (mode == Mode.TRANSIENT_FAILURE) {
            throw new TransientDownloadException("fake transient failure");
        }
        if (mode == Mode.PERMANENT_FAILURE) {
            throw new PermanentDownloadException("fake permanent failure");
        }
        if (mode == Mode.TOO_LARGE) {
            throw new TarballTooLargeDownloadException(
                    "fake tarball exceeds the size limit");
        }
        if (mode == Mode.INVALID_REQUEST) {
            throw new PermanentDownloadException("invalid repository ref: " + ref,
                    new IllegalArgumentException("invalid ref"));
        }
        if (mode == Mode.UNEXPECTED_FAILURE) {
            throw new IllegalStateException("fake unexpected failure");
        }
        if (mode == Mode.RETRY_AFTER) {
            throw new TransientDownloadException("fake rate limit with retry-after", 429, 5L);
        }
        downloads++;
        return tarballs.computeIfAbsent(ref,
                r -> ("fake-tarball:" + r.repo() + "@" + r.sha())
                        .getBytes(StandardCharsets.UTF_8)).clone();
    }

    /**
     * Tells how many tarballs were actually downloaded: every successful call
     * counts, even when the same ref is fetched again.
     *
     * @return the number of downloads
     */
    public int downloadsPerformed() {
        return downloads;
    }
}