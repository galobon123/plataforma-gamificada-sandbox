package ar.edu.utn.frc.tup.p4.runner.compile;

import java.util.List;
import java.util.concurrent.TimeUnit;

/**
 * Ends a process together with everything it started, so nothing of a compiler that took too long stays alive.
 */
@SuppressWarnings("PMD.CommentSize")
final class ProcessTree {

    /** How long to wait for a killed process to be gone. */
    private static final long GONE_SECONDS = 5;

    private ProcessTree() {
    }

    /**
     * Kills a process and everything it started. The descendants are listed first, because once the process is gone
     * its children are adopted by another one and can no longer be found; then the process is killed so it cannot
     * start more, and then the listed descendants.
     *
     * @param process the process to end
     * @return {@code true} if the process is gone within a few seconds
     * @throws InterruptedException if the wait is interrupted
     */
    static boolean kill(Process process) throws InterruptedException {
        List<ProcessHandle> descendants = process.descendants().toList();
        process.destroyForcibly();
        descendants.forEach(ProcessHandle::destroyForcibly);
        return process.waitFor(GONE_SECONDS, TimeUnit.SECONDS);
    }
}
