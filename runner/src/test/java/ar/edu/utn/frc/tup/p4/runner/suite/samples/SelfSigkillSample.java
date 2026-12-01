package ar.edu.utn.frc.tup.p4.runner.suite.samples;

import org.junit.jupiter.api.Test;

@SuppressWarnings("PMD.CommentSize")
public class SelfSigkillSample {
    @Test
    void killsItsOwnJvm() throws Exception {
        // Same exit code (137) as the cgroup OOM killer, without running out of memory.
        new ProcessBuilder("/bin/sh", "-c", "kill -KILL " + ProcessHandle.current().pid()).start().waitFor();
        Thread.sleep(10_000);
    }
}
