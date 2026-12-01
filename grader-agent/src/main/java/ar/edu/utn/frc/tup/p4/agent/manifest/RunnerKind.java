package ar.edu.utn.frc.tup.p4.agent.manifest;

import java.util.Optional;

/**
 * How the runner image of a job is executed. The manifest names it in {@code runner.kind}; a manifest without the key
 * is a {@link #JUNIT} job, so every manifest written before this key existed keeps its meaning.
 */
public enum RunnerKind {

    /** The Java runner of {@code images/java21-runner}: command line arguments, binds and {@code results.json}. */
    JUNIT("junit"),
    /**
     * An image of {@code images/} behind the layer 1 supervisor, like {@code node22-vitest}: the bundle travels on
     * stdin and the reports come back in the envelope on stdout.
     */
    VITEST("vitest"),
    /** .NET SDK with MSTest and TRX reports behind the existing supervisor. */
    DOTNET("dotnet"),
    /**
     * An ASP.NET Core service graded over loopback inside the one container: the service is started, probed until it
     * is ready and the hidden HTTP tests run against it. See {@code docs/app_doc/web-service-grading.md}.
     */
    DOTNET_WEB("dotnet_web"),
    /**
     * A Spring Boot service, started and exercised over loopback inside the one container ({@code images/java21-spring}).
     * See {@code docs/app_doc/web-service-grading.md}.
     */
    JAVA_WEB("java_web");

    /** The value as it travels in the manifest. */
    private final String wireName;

    RunnerKind(String wire) {
        this.wireName = wire;
    }

    /**
     * The value as it travels in the manifest.
     *
     * @return the lowercase name
     */
    public String wire() {
        return wireName;
    }

    /**
     * Whether the job starts a long-running service and tests it, instead of running the tests directly.
     *
     * @return true for the service kinds
     */
    public boolean isService() {
        return this == DOTNET_WEB || this == JAVA_WEB;
    }

    /**
     * Whether the job runs in the .NET image behind the supervisor.
     *
     * @return true for {@link #DOTNET} and {@link #DOTNET_WEB}
     */
    public boolean isDotnet() {
        return this == DOTNET || this == DOTNET_WEB;
    }

    /**
     * Finds the kind of a manifest value.
     *
     * @param wire the value of {@code runner.kind}
     * @return the kind, empty for an unknown value
     */
    public static Optional<RunnerKind> fromWire(String wire) {
        for (RunnerKind kind : values()) {
            if (kind.wireName.equals(wire)) {
                return Optional.of(kind);
            }
        }
        return Optional.empty();
    }
}
