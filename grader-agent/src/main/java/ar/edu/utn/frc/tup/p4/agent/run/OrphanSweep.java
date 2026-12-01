package ar.edu.utn.frc.tup.p4.agent.run;

import com.github.dockerjava.api.exception.NotFoundException;
import com.github.dockerjava.api.model.Container;
import java.io.PrintStream;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Best-effort startup sweep of orphan {@code grader-*} containers left behind on the Docker daemon.
 */
public final class OrphanSweep {

    /** Container name prefix without a leading slash. */
    private static final String NAME_PREFIX = "grader-";

    /** Container name prefix with a leading slash as returned by the Docker API. */
    private static final String SLASH_NAME_PREFIX = "/grader-";

    /** Docker container state for stopped processes. */
    private static final String STATE_EXITED = "exited";

    /** Docker container state for created but never started processes. */
    private static final String STATE_CREATED = "created";

    /** States eligible for orphan cleanup; running containers are never included. */
    private static final List<String> SWEEPABLE_STATES = List.of(STATE_EXITED, STATE_CREATED);

    private OrphanSweep() {
    }

    /**
     * Lists and removes stopped ({@code exited} or {@code created}) containers belonging to {@code grader-agent}
     * whose creation timestamp is at least {@code maxAge} older than {@code clock.instant()}.
     * Never removes running containers and never throws when the daemon fails.
     *
     * @param engine Docker engine client
     * @param maxAge minimum age for an orphan container to be removed
     * @param clock  clock used to evaluate container age
     * @param err    stream where non-fatal warnings are written
     */
    public static void sweepContainers(DockerEngine engine, Duration maxAge, Clock clock, PrintStream err) {
        Objects.requireNonNull(engine, "engine");
        Objects.requireNonNull(maxAge, "maxAge");
        Objects.requireNonNull(clock, "clock");
        Objects.requireNonNull(err, "err");
        if (maxAge.isZero() || maxAge.isNegative()) {
            throw new IllegalArgumentException("maxAge must be positive");
        }
        List<Container> containers = listStoppedContainers(engine, err);
        long nowSeconds = clock.instant().getEpochSecond();
        long minAgeSeconds = maxAge.toSeconds();
        for (Container container : containers) {
            if (isRemovableOrphan(container, nowSeconds, minAgeSeconds)) {
                removeOrphan(engine, container.getId(), err);
            }
        }
    }

    private static List<Container> listStoppedContainers(DockerEngine engine, PrintStream err) {
        try {
            List<Container> listed = engine.control()
                    .listContainersCmd()
                    .withShowAll(true)
                    .withLabelFilter(Map.of(RunnerSpec.COMPONENT_LABEL, RunnerSpec.COMPONENT))
                    .withStatusFilter(SWEEPABLE_STATES)
                    .exec();
            return listed == null ? List.of() : listed;
        } catch (RuntimeException e) {
            err.println("grader-agent: warning: could not list orphan containers ("
                    + e.getClass().getSimpleName() + ")");
            return List.of();
        }
    }

    private static boolean isRemovableOrphan(Container container, long nowSeconds, long minAgeSeconds) {
        return hasValidId(container)
                && hasGraderComponentLabel(container.getLabels())
                && hasGraderName(container.getNames())
                && isStoppedState(container.getState())
                && isOlderThanThreshold(container.getCreated(), nowSeconds, minAgeSeconds);
    }

    private static boolean hasValidId(Container container) {
        return container != null && container.getId() != null && !container.getId().isBlank();
    }

    private static boolean hasGraderComponentLabel(Map<String, String> labels) {
        return labels != null && RunnerSpec.COMPONENT.equals(labels.get(RunnerSpec.COMPONENT_LABEL));
    }

    private static boolean hasGraderName(String... names) {
        if (names == null) {
            return false;
        }
        for (String name : names) {
            if (name != null && (name.startsWith(NAME_PREFIX) || name.startsWith(SLASH_NAME_PREFIX))) {
                return true;
            }
        }
        return false;
    }

    private static boolean isStoppedState(String state) {
        return state != null && (STATE_EXITED.equalsIgnoreCase(state) || STATE_CREATED.equalsIgnoreCase(state));
    }

    private static boolean isOlderThanThreshold(Long createdSeconds, long nowSeconds, long minAgeSeconds) {
        return createdSeconds != null && createdSeconds > 0L && nowSeconds - createdSeconds >= minAgeSeconds;
    }

    private static void removeOrphan(DockerEngine engine, String containerId, PrintStream err) {
        try {
            engine.control()
                    .removeContainerCmd(containerId)
                    .withForce(false)
                    .withRemoveVolumes(true)
                    .exec();
        } catch (NotFoundException ignored) {
            // Already removed concurrently.
        } catch (RuntimeException e) {
            err.println("grader-agent: warning: could not remove orphan container " + containerId + " ("
                    + e.getClass().getSimpleName() + ")");
        }
    }
}
