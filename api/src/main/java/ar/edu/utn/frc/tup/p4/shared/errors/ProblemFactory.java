package ar.edu.utn.frc.tup.p4.shared.errors;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Component;
import org.springframework.web.util.UriUtils;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.temporal.ChronoUnit;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The one place that builds the API's error bodies, so every
 * {@code application/problem+json} response has the platform's common
 * shape (issue #287): the RFC 9457 members plus {@code code},
 * {@code params}, {@code errors} and {@code timestamp}. Before it, four
 * classes each built their own copy, and none of them had the last three.
 */
@Component
public final class ProblemFactory {

    /** Source of the {@code timestamp}; fixed in tests. */
    private final Clock clock;

    /**
     * @param systemClock the application clock
     */
    public ProblemFactory(final Clock systemClock) {
        this.clock = systemClock;
    }

    /**
     * Starts a problem about the request being answered.
     *
     * @param status the response status
     * @param code the stable error code
     * @param detail the human-readable detail; never internal data
     * @param request the request that failed, whose URI is the {@code instance}
     * @return a builder with empty {@code params} and {@code errors}
     */
    public Builder of(final HttpStatus status, final ErrorCode code, final String detail,
            final HttpServletRequest request) {
        return of(status, code, detail, request.getRequestURI());
    }

    /**
     * Starts a problem whose {@code instance} is not the current request URI,
     * as on an error dispatch, where it is {@code /error}.
     *
     * @param status the response status
     * @param code the stable error code
     * @param detail the human-readable detail; never internal data
     * @param instance the URI the client asked for
     * @return a builder with empty {@code params} and {@code errors}
     */
    public Builder of(final HttpStatus status, final ErrorCode code, final String detail,
            final String instance) {
        // Seconds, with zone: the contract's example and what every client parses.
        final String timestamp = clock.instant().truncatedTo(ChronoUnit.SECONDS).toString();
        return new Builder(status, code, detail, instance, timestamp);
    }

    /**
     * One problem being built. Not thread-safe; build it where it is answered.
     */
    public static final class Builder {

        /** Response status. */
        private final HttpStatus httpStatus;

        /** Stable error code. */
        private final ErrorCode code;

        /** Human-readable detail. */
        private final String detail;

        /** URI the problem is about. */
        private final String instance;

        /** ISO-8601 UTC instant the problem was raised. */
        private final String timestamp;

        /** Variable data of the message, in insertion order. */
        private final Map<String, Object> paramValues = new LinkedHashMap<>();

        /** Invalid fields; empty unless it is a validation problem. */
        private List<FieldViolation> fieldErrors = List.of();

        /** Extra response headers. */
        private final HttpHeaders extraHeaders = new HttpHeaders();

        /** Optional contract-specific problem type. */
        private URI typeOverride;

        private Builder(final HttpStatus responseStatus, final ErrorCode errorCode, final String detailMessage,
                final String instanceUri, final String raisedAt) {
            this.httpStatus = responseStatus;
            this.code = errorCode;
            this.detail = detailMessage;
            this.instance = instanceUri;
            this.timestamp = raisedAt;
        }

        /**
         * @param name the parameter's camelCase name
         * @param value its value; a null value is left out
         * @return this builder
         */
        public Builder param(final String name, final Object value) {
            if (value != null) {
                paramValues.put(name, value);
            }
            return this;
        }

        /**
         * @param values parameters to add, in their iteration order
         * @return this builder
         */
        public Builder params(final Map<String, ?> values) {
            values.forEach(this::param);
            return this;
        }

        /**
         * Sets both the {@code Retry-After} header and
         * {@code params.retryAfterSeconds}: the contract asks for the two, and
         * one call cannot set only one of them.
         *
         * @param seconds the suggested wait; null when there is none
         * @return this builder
         */
        public Builder retryAfter(final Long seconds) {
            if (seconds != null) {
                extraHeaders.set(HttpHeaders.RETRY_AFTER, String.valueOf(seconds));
                param("retryAfterSeconds", seconds);
            }
            return this;
        }

        /**
         * @param violations the invalid fields
         * @return this builder
         */
        public Builder errors(final List<FieldViolation> violations) {
            this.fieldErrors = List.copyOf(violations);
            return this;
        }

        /**
         * Overrides the catalog type for a receiver contract with a dedicated RFC 9457 type.
         *
         * @param type absolute problem type URI
         * @return this builder
         */
        public Builder type(final URI type) {
            this.typeOverride = type;
            return this;
        }

        /**
         * @param extra headers to send along, such as {@code Allow}
         * @return this builder
         */
        public Builder headers(final HttpHeaders extra) {
            extraHeaders.addAll(extra);
            return this;
        }

        /**
         * @return the response status
         */
        public HttpStatus status() {
            return httpStatus;
        }

        /**
         * @return a copy of the headers to send with the body
         */
        public HttpHeaders responseHeaders() {
            final HttpHeaders copy = new HttpHeaders();
            copy.addAll(extraHeaders);
            return copy;
        }

        /**
         * @return the problem body
         */
        public ProblemDetail body() {
            final ProblemDetail problem = ProblemDetail.forStatusAndDetail(httpStatus, detail);
            problem.setType(typeOverride == null ? ProblemTypeCatalog.typeFor(code.name()) : typeOverride);
            problem.setTitle(code.name());
            problem.setInstance(instanceUri());
            problem.setProperty("code", code.name());
            problem.setProperty("params", Collections.unmodifiableMap(new LinkedHashMap<>(paramValues)));
            problem.setProperty("errors", fieldErrors);
            problem.setProperty("timestamp", timestamp);
            return problem;
        }

        // A path the firewall rejected can hold characters a URI cannot;
        // failing here would turn the error answer itself into a 500.
        private URI instanceUri() {
            try {
                return URI.create(instance);
            } catch (IllegalArgumentException notAUri) {
                return URI.create(UriUtils.encodePath(instance, StandardCharsets.UTF_8));
            }
        }

        /**
         * @return the response, typed {@code application/problem+json}
         */
        public ResponseEntity<ProblemDetail> response() {
            return ResponseEntity.status(httpStatus)
                    .headers(responseHeaders())
                    .contentType(MediaType.APPLICATION_PROBLEM_JSON)
                    .body(body());
        }
    }
}
