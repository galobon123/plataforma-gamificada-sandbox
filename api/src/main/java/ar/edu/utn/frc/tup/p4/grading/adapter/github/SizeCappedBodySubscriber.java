package ar.edu.utn.frc.tup.p4.grading.adapter.github;

import ar.edu.utn.frc.tup.p4.grading.adapter.github.GitHubContentsClientHttp.TarballTooLargeException;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.http.HttpResponse;
import java.nio.ByteBuffer;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.Flow;

/**
 * Body strategy of a tarball download. Cancels the exchange as soon as more
 * than {@code maxBytes} arrive, so an oversized download never fills the heap,
 * and rejects the exchange upfront when the declared size is already too big.
 */
final class SizeCappedBodySubscriber implements HttpResponse.BodySubscriber<byte[]> {

    /** Upper bound of the accepted body, in bytes. */
    private final long maxBytes;

    /** When set, the exchange is rejected without reading the body. */
    private final TarballTooLargeException rejection;

    /** Completed with the collected bytes or with the size failure. */
    private final CompletableFuture<byte[]> body = new CompletableFuture<>();

    /** Growable accumulator of the received chunks. */
    private final ByteArrayOutputStream out = new ByteArrayOutputStream();

    /** Registered subscription, used to abort the exchange on oversize. */
    private Flow.Subscription subscription;

    /** Bytes received so far. */
    private long received;

    /**
     * @param sizeLimit the largest accepted body, in bytes
     * @param upfrontRejection the failure to report without reading; null when
     *     the body must be collected up to the limit
     */
    SizeCappedBodySubscriber(final long sizeLimit, final TarballTooLargeException upfrontRejection) {
        this.maxBytes = sizeLimit;
        this.rejection = upfrontRejection;
        if (upfrontRejection != null) {
            body.completeExceptionally(upfrontRejection);
        }
    }

    @Override
    public CompletionStage<byte[]> getBody() {
        return body;
    }

    @Override
    public void onSubscribe(final Flow.Subscription request) {
        this.subscription = request;
        if (rejection != null) {
            request.cancel();
            return;
        }
        request.request(Long.MAX_VALUE);
    }

    @Override
    public void onNext(final List<ByteBuffer> buffers) {
        for (final ByteBuffer buffer : buffers) {
            if (body.isDone()) {
                return;
            }
            final int size = buffer.remaining();
            if (received + size <= maxBytes) {
                append(buffer, size);
            } else {
                subscription.cancel();
                reject();
                return;
            }
        }
    }

    @Override
    public void onError(final Throwable throwable) {
        body.completeExceptionally(throwable);
    }

    @Override
    public void onComplete() {
        if (rejection != null) {
            return;
        }
        try (ByteArrayOutputStream done = out) {
            body.complete(done.toByteArray());
        } catch (final IOException closeFailure) {
            body.completeExceptionally(closeFailure);
        }
    }

    private void append(final ByteBuffer buffer, final int size) {
        final byte[] chunk = new byte[size];
        buffer.get(chunk);
        received += size;
        out.write(chunk, 0, chunk.length);
    }

    private void reject() {
        body.completeExceptionally(new TarballTooLargeException(
                "tarball exceeds the configured limit of " + maxBytes + " bytes"));
    }
}

