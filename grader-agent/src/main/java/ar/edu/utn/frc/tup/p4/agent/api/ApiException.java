package ar.edu.utn.frc.tup.p4.agent.api;

import java.net.HttpURLConnection;
import java.time.Duration;
import java.util.Optional;
import java.util.regex.Pattern;

/** A call to the grading API failed; the message never has a token or a body. */
public final class ApiException extends Exception {

    private static final long serialVersionUID = 1L;
    /** A Retry-After in seconds: digits only, short enough to fit a long. */
    private static final Pattern DELAY_SECONDS = Pattern.compile("\\d{1,9}");

    /** Why the call failed. */
    public enum Kind {
        /** No token could be obtained, so nothing was sent. */
        CREDENTIAL,
        /** The server answered with a status the call does not accept. */
        REJECTED,
        /** The connection or the exchange failed or was interrupted. */
        TRANSPORT,
        /** The whole exchange, body included, took longer than its deadline. */
        TIMEOUT,
        /** The server accepted the call but the body was longer than its limit. */
        TOO_LARGE,
        /** The server answered 200 but the manifest failed validation. */
        INVALID_MANIFEST
    }

    /** What went wrong. */
    private final Kind failure;
    /** HTTP status of the response headers, or 0 when none arrived. */
    private final int httpStatus;
    /** The {@code code} of the problem body, or null when there was none. */
    private final String problemCode;
    /** The wait the server asked for with {@code Retry-After}, or null when it sent none. */
    private final Duration retryAfterWait;

    private ApiException(Kind kind, String message, int status, String code, Duration retryAfter, Throwable cause) {
        super(message, cause);
        this.failure = kind;
        this.httpStatus = status;
        this.problemCode = code;
        this.retryAfterWait = retryAfter;
    }

    /**
     * Creates the exception for a failure with no HTTP answer.
     *
     * @param kind    the failure kind, not {@link Kind#REJECTED}
     * @param message the failure description, with no body text
     * @param cause   the underlying failure
     * @return the exception
     */
    static ApiException failed(Kind kind, String message, Throwable cause) {
        return failed(kind, message, 0, cause);
    }

    // Same, for a failure after the headers arrived; status is theirs.
    static ApiException failed(Kind kind, String message, int status, Throwable cause) {
        return new ApiException(kind, message, status, null, null, cause);
    }

    /**
     * Creates the exception for a status the call does not accept.
     *
     * @param operation what was being asked, for the message
     * @param status    the HTTP status
     * @param code      the validated problem code, or null
     * @return the exception
     */
    static ApiException rejected(String operation, int status, String code) {
        return rejected(operation, status, code, null);
    }

    // Same, with the wait the server asked for in Retry-After; null when it sent none.
    static ApiException rejected(String operation, int status, String code, Duration retryAfter) {
        String suffix = code == null ? "" : " (" + code + ")";
        return new ApiException(Kind.REJECTED, operation + " was rejected with HTTP status " + status + suffix,
                status, code, retryAfter, null);
    }

    /**
     * Creates the exception for a status whose body could not be read.
     *
     * @param operation what was being asked, for the message
     * @param status    the HTTP status
     * @param retryAfter the wait the server asked for, or null
     * @param cause     why the body could not be read
     * @return the exception
     */
    static ApiException rejectedUnread(String operation, int status, Duration retryAfter, Throwable cause) {
        return new ApiException(Kind.REJECTED, operation + " was rejected with HTTP status " + status, status,
                null, retryAfter, cause);
    }

    /**
     * Tells why the call failed.
     *
     * @return the failure kind
     */
    public Kind kind() {
        return failure;
    }

    /**
     * Returns the HTTP status the server answered with, whatever the failure.
     * A 200 here means the call was accepted and the failure came later,
     * while the body was read or checked.
     *
     * @return the status of the headers, or 0 when none arrived
     */
    public int status() {
        return httpStatus;
    }

    // Only the delay-seconds form counts; a date or anything else is as if there were no header.
    static Duration parseRetryAfter(String header) {
        if (header == null || !DELAY_SECONDS.matcher(header.strip()).matches()) {
            return null;
        }
        return Duration.ofSeconds(Long.parseLong(header.strip()));
    }

    /**
     * Tells whether sending the same request again can succeed: the exchange failed
     * or timed out, or a gateway answered 502, 503 or 504. A 4xx, a 500 or a body
     * that is too large would get the same answer again.
     *
     * @return true for a failure of transport, not of the request itself
     */
    public boolean isTransient() {
        boolean gateway = httpStatus == HttpURLConnection.HTTP_BAD_GATEWAY
                || httpStatus == HttpURLConnection.HTTP_UNAVAILABLE
                || httpStatus == HttpURLConnection.HTTP_GATEWAY_TIMEOUT;
        return switch (failure) {
            // A status already received, say a 409 followed by a stalled body, is not transient.
            case TRANSPORT, TIMEOUT -> httpStatus == 0 || gateway
                    || httpStatus >= HttpURLConnection.HTTP_OK && httpStatus < HttpURLConnection.HTTP_MULT_CHOICE;
            case REJECTED -> gateway;
            default -> false;
        };
    }

    /**
     * Returns the wait the server asked for in {@code Retry-After}.
     *
     * @return the wait, empty when the header was missing or not a number of seconds
     */
    public Optional<Duration> retryAfter() {
        return Optional.ofNullable(retryAfterWait);
    }

    /**
     * Returns the {@code code} the server put in its problem body.
     *
     * @return the code, empty when the body had none or it was not trustworthy
     */
    public Optional<String> code() {
        return Optional.ofNullable(problemCode);
    }
}
