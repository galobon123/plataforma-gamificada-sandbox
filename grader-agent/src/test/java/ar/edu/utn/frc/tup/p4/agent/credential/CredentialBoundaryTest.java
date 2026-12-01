package ar.edu.utn.frc.tup.p4.agent.credential;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Flow;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@DisplayName("BoundedBodySubscriber boundary tests")
class CredentialBoundaryTest {

    @Nested
    @DisplayName("BoundedBodySubscriber boundary and overflow behavior")
    class BoundedBodySubscriberTests {

        private static class DummySubscription implements Flow.Subscription {
            private final AtomicBoolean cancelled = new AtomicBoolean(false);

            @Override
            public void request(long n) {
            }

            @Override
            public void cancel() {
                cancelled.set(true);
            }

            public boolean isCancelled() {
                return cancelled.get();
            }
        }

        @Test
        void emptyBodyWithinZeroLimit() throws Exception {
            BoundedBodySubscriber subscriber = new BoundedBodySubscriber(0);
            DummySubscription subscription = new DummySubscription();
            subscriber.onSubscribe(subscription);

            subscriber.onNext(List.of(ByteBuffer.wrap(new byte[0])));
            subscriber.onComplete();

            assertThat(subscriber.overflowed()).isFalse();
            assertThat(subscription.isCancelled()).isFalse();
            byte[] body = subscriber.getBody().toCompletableFuture().get();
            assertThat(body).isEmpty();
        }

        @Test
        void bodyExceedingZeroLimitOverflowsImmediately() {
            BoundedBodySubscriber subscriber = new BoundedBodySubscriber(0);
            DummySubscription subscription = new DummySubscription();
            subscriber.onSubscribe(subscription);

            subscriber.onNext(List.of(ByteBuffer.wrap(new byte[]{1})));

            assertThat(subscriber.overflowed()).isTrue();
            assertThat(subscription.isCancelled()).isTrue();

            assertThatThrownBy(() -> subscriber.getBody().toCompletableFuture().get())
                    .isInstanceOf(ExecutionException.class)
                    .hasCauseInstanceOf(IOException.class)
                    .hasMessageContaining("response body exceeds 0 bytes");
        }

        @Test
        void bodyAtExactLimitCompletesNormally() throws Exception {
            byte[] data = "exact-limit-bytes".getBytes(StandardCharsets.UTF_8);
            BoundedBodySubscriber subscriber = new BoundedBodySubscriber(data.length);
            DummySubscription subscription = new DummySubscription();
            subscriber.onSubscribe(subscription);

            subscriber.onNext(List.of(ByteBuffer.wrap(data)));
            subscriber.onComplete();

            assertThat(subscriber.overflowed()).isFalse();
            assertThat(subscription.isCancelled()).isFalse();
            byte[] body = subscriber.getBody().toCompletableFuture().get();
            assertThat(body).isEqualTo(data);
        }

        @Test
        void bodyOneByteOverLimitOverflowsAndCancelsSubscription() {
            byte[] data = "exact-limit-bytes+".getBytes(StandardCharsets.UTF_8);
            BoundedBodySubscriber subscriber = new BoundedBodySubscriber(data.length - 1);
            DummySubscription subscription = new DummySubscription();
            subscriber.onSubscribe(subscription);

            subscriber.onNext(List.of(ByteBuffer.wrap(data)));

            assertThat(subscriber.overflowed()).isTrue();
            assertThat(subscription.isCancelled()).isTrue();

            assertThatThrownBy(() -> subscriber.getBody().toCompletableFuture().get())
                    .isInstanceOf(ExecutionException.class)
                    .hasCauseInstanceOf(IOException.class)
                    .hasMessageContaining("response body exceeds " + (data.length - 1) + " bytes");
        }

        @Test
        void multipleChunksAcrossLimitTriggersOverflowOnCrossingChunk() {
            BoundedBodySubscriber subscriber = new BoundedBodySubscriber(10);
            DummySubscription subscription = new DummySubscription();
            subscriber.onSubscribe(subscription);

            byte[] chunk1 = new byte[6];
            byte[] chunk2 = new byte[3];
            byte[] chunk3 = new byte[2]; // total: 11 > 10

            subscriber.onNext(List.of(ByteBuffer.wrap(chunk1)));
            assertThat(subscriber.overflowed()).isFalse();

            subscriber.onNext(List.of(ByteBuffer.wrap(chunk2)));
            assertThat(subscriber.overflowed()).isFalse();

            subscriber.onNext(List.of(ByteBuffer.wrap(chunk3)));
            assertThat(subscriber.overflowed()).isTrue();
            assertThat(subscription.isCancelled()).isTrue();
        }

        @Test
        void signalsAfterOverflowAreIgnored() {
            BoundedBodySubscriber subscriber = new BoundedBodySubscriber(5);
            DummySubscription subscription = new DummySubscription();
            subscriber.onSubscribe(subscription);

            subscriber.onNext(List.of(ByteBuffer.wrap(new byte[6])));
            assertThat(subscriber.overflowed()).isTrue();

            // Subsequent signals should be safely dropped without exception
            subscriber.onNext(List.of(ByteBuffer.wrap(new byte[100])));
            subscriber.onError(new RuntimeException("subsequent error"));
            subscriber.onComplete();

            assertThat(subscriber.overflowed()).isTrue();
        }

        @Test
        void upstreamErrorBeforeOverflowPropagatesProperly() {
            BoundedBodySubscriber subscriber = new BoundedBodySubscriber(100);
            DummySubscription subscription = new DummySubscription();
            subscriber.onSubscribe(subscription);

            RuntimeException upstreamError = new RuntimeException("connection reset");
            subscriber.onError(upstreamError);

            assertThatThrownBy(() -> subscriber.getBody().toCompletableFuture().get())
                    .isInstanceOf(ExecutionException.class)
                    .hasCause(upstreamError);
            assertThat(subscriber.overflowed()).isFalse();
        }
    }
}
