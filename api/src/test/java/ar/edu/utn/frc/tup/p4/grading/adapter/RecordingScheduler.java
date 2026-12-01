package ar.edu.utn.frc.tup.p4.grading.adapter;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** Records scheduler port observations in the Spring context that owns this test bean. */
final class RecordingScheduler {

    /** Arguments received by the scheduled port. */
    private final List<Integer> arguments = new CopyOnWriteArrayList<>();

    /** Invocation sequence used to simulate a transient first-call failure. */
    private final AtomicInteger callCount = new AtomicInteger();

    /** Transaction boundaries observed by the port. */
    private final List<Boolean> transactionStates = new CopyOnWriteArrayList<>();

    int recordCall(final int argument) {
        arguments.add(argument);
        return callCount.incrementAndGet();
    }

    List<Integer> calls() {
        return List.copyOf(arguments);
    }

    void recordTransaction() {
        transactionStates.add(TransactionSynchronizationManager.isActualTransactionActive());
    }

    List<Boolean> transactions() {
        return List.copyOf(transactionStates);
    }
}
