package ar.edu.utn.frc.tup.p4.agent.run;

import ar.edu.utn.frc.tup.p4.agent.result.Evidence;
import com.github.dockerjava.api.async.ResultCallback;
import com.github.dockerjava.api.model.Frame;
import com.github.dockerjava.api.model.StreamType;

/** Receives the frames of the logs and keeps the tail of each stream. */
final class LogCollector extends ResultCallback.Adapter<Frame> {

    /** Tail of standard output. */
    private final TailBuffer stdout;
    /** Tail of standard error. */
    private final TailBuffer stderr;

    /**
     * Creates the collector.
     *
     * @param capacity most bytes kept per stream
     */
    LogCollector(int capacity) {
        this.stdout = new TailBuffer(capacity);
        this.stderr = new TailBuffer(capacity);
    }

    @Override
    public void onNext(Frame frame) {
        if (frame.getStreamType() == StreamType.STDERR) {
            stderr.append(frame.getPayload());
        } else {
            stdout.append(frame.getPayload());
        }
    }

    /**
     * What was collected.
     *
     * @return both tails, truncated when either was cut
     */
    Evidence evidence() {
        return new Evidence(stdout.text(), stderr.text(), stdout.truncated() || stderr.truncated());
    }
}
