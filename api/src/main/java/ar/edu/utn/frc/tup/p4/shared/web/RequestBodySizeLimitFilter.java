package ar.edu.utn.frc.tup.p4.shared.web;

import ar.edu.utn.frc.tup.p4.shared.errors.ErrorCode;
import ar.edu.utn.frc.tup.p4.shared.errors.ProblemFactory;
import ar.edu.utn.frc.tup.p4.shared.errors.ProblemResponseWriter;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ReadListener;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletInputStream;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;

// Runs after correlation and organization-context checks, so a 413 is logged
// with its request id and missing organizations are hidden before body parsing.
/**
 * Caps the body of the API's own routes (issue #326). A declared length over
 * the cap is a 413 before any byte is read. A body without one (chunked) is
 * cut once it passes the cap, with a {@link RequestBodyTooLargeException}.
 * The agent routes under the public path keep their own cap (HU-3.1-T5).
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 2)
public final class RequestBodySizeLimitFilter extends OncePerRequestFilter {

    /** Detail of the 413; the cap goes in {@code params.max}. */
    private static final String TOO_LARGE_DETAIL = "The request body exceeds the accepted size.";

    /** Largest accepted body, in bytes. */
    private final long maxBytes;

    /** Prefix of the API's routes, as {@code /api/sandbox/}. */
    private final String apiPrefix;

    /** Prefix of the agent routes, as {@code /api/sandbox/public/}. */
    private final String agentPrefix;

    /** Writes the 413 as problem+json. */
    private final ProblemResponseWriter writer;

    /** Builds the 413. */
    private final ProblemFactory problems;

    /**
     * @param max largest accepted body, in bytes; must be positive
     * @param privatePath the API's prefix
     * @param publicPath the agent routes' prefix
     * @param responseWriter writes the 413 as problem+json
     * @param problemFactory builds the 413
     */
    public RequestBodySizeLimitFilter(@Value("${app.api.max-request-body-bytes}") final long max,
            @Value("${app.api.private-path}") final String privatePath,
            @Value("${app.api.public-path}") final String publicPath,
            final ProblemResponseWriter responseWriter, final ProblemFactory problemFactory) {
        super();
        if (max <= 0) {
            throw new IllegalArgumentException("app.api.max-request-body-bytes must be positive, got " + max);
        }
        this.maxBytes = max;
        this.apiPrefix = privatePath + "/";
        this.agentPrefix = publicPath + "/";
        this.writer = responseWriter;
        this.problems = problemFactory;
    }

    @Override
    protected boolean shouldNotFilter(final HttpServletRequest request) {
        final String uri = request.getRequestURI();
        return !uri.startsWith(apiPrefix) || uri.startsWith(agentPrefix);
    }

    @Override
    protected void doFilterInternal(final HttpServletRequest request, final HttpServletResponse response,
            final FilterChain chain) throws ServletException, IOException {
        if (request.getContentLengthLong() > maxBytes) {
            writer.write(response, problems.of(HttpStatus.PAYLOAD_TOO_LARGE, ErrorCode.PAYLOAD_TOO_LARGE,
                    TOO_LARGE_DETAIL, request).param("max", maxBytes));
            return;
        }
        chain.doFilter(new CappedRequest(request, maxBytes), response);
    }

    /** The request with its body capped at {@code max} bytes. */
    private static final class CappedRequest extends HttpServletRequestWrapper {

        /** Largest accepted body, in bytes. */
        private final long max;

        /** Opened on first use, so the body is wrapped once. */
        private ServletInputStream capped;

        CappedRequest(final HttpServletRequest request, final long maxBytes) {
            super(request);
            this.max = maxBytes;
        }

        @Override
        public ServletInputStream getInputStream() throws IOException {
            if (capped == null) {
                capped = new CappedInputStream(super.getInputStream(), max);
            }
            return capped;
        }

        @Override
        public BufferedReader getReader() throws IOException {
            final String encoding = getCharacterEncoding();
            final Charset charset = encoding == null ? StandardCharsets.ISO_8859_1 : Charset.forName(encoding);
            return new BufferedReader(new InputStreamReader(getInputStream(), charset));
        }
    }

    /** Fails once more than {@code max} bytes were read; never reads past one more. */
    private static final class CappedInputStream extends ServletInputStream {

        /** The container's stream. */
        private final ServletInputStream delegate;

        /** Largest accepted body, in bytes. */
        private final long max;

        /** Bytes read so far. */
        private long total;

        CappedInputStream(final ServletInputStream in, final long maxBytes) {
            super();
            this.delegate = in;
            this.max = maxBytes;
        }

        @Override
        public int read() throws IOException {
            final int b = delegate.read();
            if (b != -1) {
                count(1);
            }
            return b;
        }

        @Override
        public int read(final byte[] buffer, final int offset, final int length) throws IOException {
            // At most one byte past the cap: enough to know the body is too large.
            final int allowed = (int) Math.min(length, max - total + 1);
            final int n = delegate.read(buffer, offset, allowed);
            if (n > 0) {
                count(n);
            }
            return n;
        }

        private void count(final int n) throws RequestBodyTooLargeException {
            total += n;
            if (total > max) {
                throw new RequestBodyTooLargeException(max);
            }
        }

        @Override
        public boolean isFinished() {
            return delegate.isFinished();
        }

        @Override
        public boolean isReady() {
            return delegate.isReady();
        }

        @Override
        public void setReadListener(final ReadListener listener) {
            delegate.setReadListener(listener);
        }
    }
}
