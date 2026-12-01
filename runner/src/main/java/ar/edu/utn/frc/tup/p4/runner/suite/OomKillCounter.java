package ar.edu.utn.frc.tup.p4.runner.suite;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.OptionalLong;

/**
 * Reads how many processes the cgroup OOM killer has killed so far
 * ({@code oom_kill} of cgroup v2 {@code memory.events}).
 */
final class OomKillCounter implements SuiteRunner.OomKills {

    /** Key of the OOM kill count in memory.events. */
    private static final String OOM_KILL = "oom_kill ";

    /** The memory.events file of the cgroup. */
    private final Path memoryEvents;

    /**
     * Creates a counter over a memory.events file.
     *
     * @param memoryEventsPath the memory.events file of the cgroup
     */
    OomKillCounter(Path memoryEventsPath) {
        this.memoryEvents = memoryEventsPath;
    }

    /**
     * The counter at the root of the runner's cgroup namespace,
     * which in the runner container is its own cgroup.
     *
     * @return a counter over /sys/fs/cgroup/memory.events
     */
    static OomKillCounter ofOwnCgroup() {
        return new OomKillCounter(Path.of("/sys/fs/cgroup/memory.events"));
    }

    /**
     * Reads the count.
     *
     * @return the count, or empty when it cannot be read
     *         (no cgroup v2, missing key or a malformed value)
     */
    @Override
    public OptionalLong read() {
        List<String> lines;
        try {
            lines = Files.readAllLines(memoryEvents);
        } catch (IOException e) {
            return OptionalLong.empty();
        }
        for (String line : lines) {
            if (line.startsWith(OOM_KILL)) {
                try {
                    return OptionalLong.of(Long.parseLong(line.substring(OOM_KILL.length()).trim()));
                } catch (NumberFormatException e) {
                    return OptionalLong.empty();
                }
            }
        }
        return OptionalLong.empty();
    }
}
