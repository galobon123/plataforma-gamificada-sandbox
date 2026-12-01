package ar.edu.utn.frc.tup.p4.grading.adapter.github;

import ar.edu.utn.frc.tup.p4.grading.adapter.github.GitHubContentsClientHttp.TarballTooLargeException;
import org.junit.jupiter.api.Test;

import java.nio.ByteBuffer;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Flow;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The size cap is what keeps a hostile or huge tarball from filling the heap. */
class SizeCappedBodySubscriberTest {

    /** A subscription that records whether it was cancelled and how much was requested. */
    private static final class RecordingSubscription implements Flow.Subscription {
        final AtomicBoolean cancelled = new AtomicBoolean();
        final AtomicLong requested = new AtomicLong();

        @Override
        public void request(final long n) {
            requested.addAndGet(n);
        }

        @Override
        public void cancel() {
            cancelled.set(true);
        }
    }

    private static ByteBuffer bytes(final int count) {
        final byte[] data = new byte[count];
        for (int i = 0; i < count; i++) {
            data[i] = (byte) i;
        }
        return ByteBuffer.wrap(data);
    }

    private static Throwable failureOf(final CompletableFuture<byte[]> future) {
        final ExecutionException e = assertThrows(ExecutionException.class, future::get);
        return e.getCause();
    }

    @Test
    void collectsEveryChunkWhenTheBodyFitsTheLimit() throws Exception {
        final SizeCappedBodySubscriber subscriber = new SizeCappedBodySubscriber(10, null);
        final RecordingSubscription subscription = new RecordingSubscription();

        subscriber.onSubscribe(subscription);
        subscriber.onNext(List.of(ByteBuffer.wrap(new byte[] {1, 2, 3}), ByteBuffer.wrap(new byte[] {4, 5})));
        subscriber.onComplete();

        assertArrayEquals(new byte[] {1, 2, 3, 4, 5}, subscriber.getBody().toCompletableFuture().get());
        assertFalse(subscription.cancelled.get());
        assertTrue(subscription.requested.get() == Long.MAX_VALUE, "an unbounded demand is requested");
    }

    @Test
    void aBodyExactlyAtTheLimitIsAccepted() throws Exception {
        final SizeCappedBodySubscriber subscriber = new SizeCappedBodySubscriber(4, null);
        subscriber.onSubscribe(new RecordingSubscription());

        subscriber.onNext(List.of(bytes(4)));
        subscriber.onComplete();

        assertArrayEquals(new byte[] {0, 1, 2, 3}, subscriber.getBody().toCompletableFuture().get());
    }

    @Test
    void cancelsTheExchangeAndFailsAsSoonAsTheLimitIsCrossed() {
        final SizeCappedBodySubscriber subscriber = new SizeCappedBodySubscriber(4, null);
        final RecordingSubscription subscription = new RecordingSubscription();
        subscriber.onSubscribe(subscription);

        subscriber.onNext(List.of(bytes(3), bytes(2)));

        assertTrue(subscription.cancelled.get());
        final Throwable failure = failureOf(subscriber.getBody().toCompletableFuture());
        assertInstanceOf(TarballTooLargeException.class, failure);
        assertTrue(failure.getMessage().contains("4 bytes"));
    }

    @Test
    void chunksAfterTheFailureAreIgnoredAndCompletionDoesNotRevertIt() {
        final SizeCappedBodySubscriber subscriber = new SizeCappedBodySubscriber(2, null);
        subscriber.onSubscribe(new RecordingSubscription());

        subscriber.onNext(List.of(bytes(5)));
        subscriber.onNext(List.of(bytes(1)));
        subscriber.onComplete();

        assertInstanceOf(TarballTooLargeException.class, failureOf(subscriber.getBody().toCompletableFuture()));
    }

    @Test
    void anUpfrontRejectionFailsWithoutReadingAnything() {
        final TarballTooLargeException declared = new TarballTooLargeException("declared size too big");
        final SizeCappedBodySubscriber subscriber = new SizeCappedBodySubscriber(10, declared);
        final RecordingSubscription subscription = new RecordingSubscription();

        subscriber.onSubscribe(subscription);
        subscriber.onComplete();

        assertTrue(subscription.cancelled.get());
        assertTrue(subscription.requested.get() == 0, "nothing is requested from a rejected exchange");
        assertTrue(failureOf(subscriber.getBody().toCompletableFuture()) == declared);
    }

    @Test
    void aTransportErrorIsPropagatedToTheBody() {
        final SizeCappedBodySubscriber subscriber = new SizeCappedBodySubscriber(10, null);
        final IllegalStateException boom = new IllegalStateException("connection reset");
        subscriber.onSubscribe(new RecordingSubscription());

        subscriber.onError(boom);

        assertTrue(failureOf(subscriber.getBody().toCompletableFuture()) == boom);
    }

    @Test
    void anEmptyBodyCompletesWithAnEmptyArray() throws Exception {
        final SizeCappedBodySubscriber subscriber = new SizeCappedBodySubscriber(10, null);
        subscriber.onSubscribe(new RecordingSubscription());

        subscriber.onComplete();

        assertArrayEquals(new byte[0], subscriber.getBody().toCompletableFuture().get());
    }
}
