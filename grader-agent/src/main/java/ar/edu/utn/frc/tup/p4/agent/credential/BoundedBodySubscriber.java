package ar.edu.utn.frc.tup.p4.agent.credential;

import java.io.IOException;
import java.net.http.HttpResponse;
import java.nio.ByteBuffer;
import java.util.List;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.Flow;

/** Collects a body, failing rather than cutting it past a limit. */
public final class BoundedBodySubscriber implements HttpResponse.BodySubscriber<byte[]> {

    /** Does the actual collecting. */
    private final HttpResponse.BodySubscriber<byte[]> delegate = HttpResponse.BodySubscribers.ofByteArray();
    /** Largest body accepted, in bytes. */
    private final long limit;
    /** The upstream subscription, cancelled on overflow. */
    private Flow.Subscription subscription;
    /** Bytes seen so far. */
    private long received;
    /** Set once the limit was passed; later signals are dropped. */
    private volatile boolean limitPassed;

    /**
     * Creates the subscriber.
     *
     * @param maxBytes largest body accepted, in bytes
     */
    public BoundedBodySubscriber(long maxBytes) {
        this.limit = maxBytes;
    }

    /**
     * Tells whether the body went past the limit and was dropped.
     *
     * @return true once the limit was passed
     */
    public boolean overflowed() {
        return limitPassed;
    }

    @Override
    public CompletionStage<byte[]> getBody() {
        return delegate.getBody();
    }

    @Override
    public void onSubscribe(Flow.Subscription upstream) {
        this.subscription = upstream;
        delegate.onSubscribe(upstream);
    }

    @Override
    public void onNext(List<ByteBuffer> items) {
        if (limitPassed) {
            return;
        }
        for (ByteBuffer item : items) {
            received += item.remaining();
        }
        if (received > limit) {
            limitPassed = true;
            subscription.cancel();
            delegate.onError(new IOException("response body exceeds " + limit + " bytes"));
            return;
        }
        delegate.onNext(items);
    }

    @Override
    public void onError(Throwable failure) {
        if (!limitPassed) {
            delegate.onError(failure);
        }
    }

    @Override
    public void onComplete() {
        if (!limitPassed) {
            delegate.onComplete();
        }
    }
}
