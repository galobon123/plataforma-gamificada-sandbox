package ar.edu.utn.frc.tup.p4.grading.domain.port;

/**
 * Output port for the download failure count (HU-2.3-T6, #461). The step
 * reports one failure per job that ends INFRA_FAILED because a tarball
 * could not be downloaded.
 */
public interface DownloadFailures {

    /** Records one download failure. */
    void recordFailure();
}
