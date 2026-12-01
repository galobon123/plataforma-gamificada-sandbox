package ar.edu.utn.frc.tup.p4.grading.domain.manifest;

/**
 * How the agent executes the runner image of a job. It travels in {@code runner.kind}, left out for the Java runner so
 * that every manifest written before the key existed keeps its meaning.
 */
public enum RunnerKind {

    /** The Java runner of {@code images/java21-runner}: the default, never written. */
    JUNIT("junit"),
    /** An image behind the layer 1 supervisor that runs Vitest ({@code node22-vitest}). */
    VITEST("vitest"),
    /** .NET SDK with MSTest and TRX reports behind the existing supervisor. */
    DOTNET("dotnet"),
    /** A student ASP.NET Core service started and probed by the .NET supervised web runner. */
    DOTNET_WEB("dotnet_web"),
    /** A student Spring Boot service, graded over loopback inside the one container (see RuntimeKind.SPRING). */
    JAVA_WEB("java_web");

    /** The value as it travels in the manifest. */
    private final String wireName;

    RunnerKind(final String wire) {
        this.wireName = wire;
    }

    /**
     * @return the value of {@code runner.kind}
     */
    public String wire() {
        return wireName;
    }
}
