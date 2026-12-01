package ar.edu.utn.frc.tup.p4.sqlops.adapter.runner;

import ar.edu.utn.frc.tup.p4.agent.run.RunException;
import com.github.dockerjava.api.exception.DockerException;
import java.io.IOException;
import java.io.UncheckedIOException;

/** Turns a failed Docker call of the SQL worker into a message that says what is missing and how to fix it.
 * Only the failure class, the HTTP status and the configured endpoint are used; a daemon message may quote data. */
final class DockerAccessDiagnosis {
    /** Status of a request the Docker proxy refused. */
    private static final int HTTP_FORBIDDEN = 403;
    /** Status of an image or container the daemon does not have. */
    private static final int HTTP_NOT_FOUND = 404;
    /** Start of the message RunnerContainer gives to a failed daemon call. */
    private static final String DAEMON_CALL = "docker daemon call";
    /** Endpoint the Docker client falls back to when DOCKER_HOST is not set. */
    private static final String DEFAULT_ENDPOINT = "unix:///var/run/docker.sock";

    private DockerAccessDiagnosis() {
    }

    /** Describes a failure with its remedy.
     * @param failure what the canary or an operation threw
     * @param dockerHost value of DOCKER_HOST, or null when unset
     * @return one line, free of daemon output
     */
    static String describe(Exception failure, String dockerHost) {
        String base = failure instanceof RunException ? failure.getMessage() : failure.getClass().getSimpleName();
        String endpoint = dockerHost == null || dockerHost.isBlank() ? "unset (default " + DEFAULT_ENDPOINT + ")" : dockerHost;
        for (Throwable cursor = failure; cursor != null; cursor = cursor.getCause()) {
            String remedy = remedyOf(cursor, endpoint);
            if (!remedy.isEmpty()) {
                return base + " [" + remedy + "]";
            }
        }
        // A container that ran and failed (exit code, bad report) is not an access problem: say nothing more.
        return base != null && base.startsWith(DAEMON_CALL)
                ? base + " [DOCKER_HOST=" + endpoint + "; check that the Docker proxy of this worker is up and allows the call]"
                : base;
    }

    // What to do about one link of the cause chain, or empty when it says nothing about Docker access.
    private static String remedyOf(Throwable cause, String endpoint) {
        int status = cause instanceof DockerException refused ? refused.getHttpStatus() : 0;
        if (status == HTTP_FORBIDDEN) {
            return "the Docker proxy refused the call with HTTP 403: its allow-list must permit "
                    + "containers create, start, attach, wait, kill, logs, inspect, remove and list";
        }
        if (status == HTTP_NOT_FOUND) {
            return "the Docker daemon does not have the SQL image: run docker pull of the exact APP_SQL_IMAGE "
                    + "digest on the host of this worker; the proxy does not allow pulls";
        }
        if (cause instanceof IOException || cause instanceof UncheckedIOException) {
            return "no Docker endpoint answers at DOCKER_HOST=" + endpoint + ": this SQL worker process needs "
                    + "the Docker proxy socket mounted and DOCKER_HOST=unix://<path of that socket>; a public API "
                    + "process must run with APP_SQL_WORKER_ENABLED=false";
        }
        return "";
    }
}
