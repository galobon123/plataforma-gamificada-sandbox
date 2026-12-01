package ar.edu.utn.frc.tup.p4.agent.result;

import com.fasterxml.jackson.annotation.JsonValue;

/** Closed set of reasons for an {@code INFRA_ERROR} (D12). */
public enum CauseCode {
    /** There is no {@code results.json}. */
    RESULTS_MISSING("results_missing"),
    /** {@code results.json} is a link, a FIFO, a directory or a device. */
    RESULTS_NOT_REGULAR_FILE("results_not_regular_file"),
    /** {@code results.json} is over the read cap. */
    RESULTS_TOO_LARGE("results_too_large"),
    /** {@code results.json} could not be read. */
    RESULTS_UNREADABLE("results_unreadable"),
    /** {@code results.json} is not a valid v1 document. */
    RESULTS_INVALID("results_invalid"),
    /** The scoring data does not fit in {@code max_result_bytes}. */
    RESULT_TOO_LARGE("result_too_large"),
    /** {@code max_result_bytes} is below the floor. */
    INVALID_RESULT_LIMIT("invalid_result_limit"),
    /** The runner exited with a code other than 0. */
    RUNNER_FAILED("runner_failed"),
    /** {@code source.tar} or {@code tests.tar} could not be downloaded. */
    DOWNLOAD_FAILED("download_failed"),
    /** {@code tests.tar} is corrupt, unsafe or has no test source. */
    TESTS_ARCHIVE_REJECTED("tests_archive_rejected"),
    /** {@code source.tar} was refused or could not be read or extracted. */
    SOURCE_ARCHIVE_REJECTED("source_archive_rejected"),
    /** The run folder could not be created in the work directory. */
    RUN_FOLDER_UNAVAILABLE("run_folder_unavailable"),
    /** The runner container could not be started or waited for. */
    RUNNER_UNAVAILABLE("runner_unavailable"),
    /** The result was built but the POST of it failed. */
    RESULT_NOT_DELIVERED("result_not_delivered"),
    /** The manifest arrived with a 200 but is invalid, too large or cut. */
    MANIFEST_REJECTED("manifest_rejected"),
    /** An unexpected failure of the agent itself, after the manifest. */
    INTERNAL_ERROR("internal_error"),
    /** The job asks for a service stack the runner images cannot execute (for example a Java web service). */
    SERVICE_RUNNER_UNAVAILABLE("service_runner_unavailable"),
    /** A web service job left processes behind after the run, so its results are not trusted. */
    SERVICE_PROCESS_SURVIVED("service_process_survived"),
    /** The wall-clock deadline was exceeded due to slow infrastructure or high CPU contention. */
    WALL_CLOCK_EXCEEDED("wall_clock_exceeded");

    /** The code as it travels on the wire. */
    private final String wireName;

    CauseCode(String code) {
        this.wireName = code;
    }

    /**
     * The code as it travels on the wire.
     *
     * @return the snake_case code
     */
    @JsonValue
    public String wire() {
        return wireName;
    }
}
