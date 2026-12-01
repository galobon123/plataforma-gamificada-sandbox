package ar.edu.utn.frc.tup.p4.agent.run;

/** Explicit integration-only binding of a local image ID to the real production lifecycle. */
public final class LocalSqlImages {
    private LocalSqlImages() {
    }

    public static SqlContainerExecutor executor(DockerEngine engine) {
        String image = engine.control().inspectImageCmd(System.getProperty("sandbox.sql.image", "sandbox-sql-h2:local")).exec().getId();
        return new SqlContainerExecutor(new ContainerRunner() {
            @Override
            public RunnerRun run(RunnerJob job, byte[] tests) throws RunException {
                throw new RunException("local SQL fixture only accepts supervised work");
            }

            @Override
            public RunnerRun runSupervised(SupervisedJob job, byte[] stdin) throws RunException {
                return new RunnerContainer(engine, System.err).executeSupervised(new SupervisedJob(image, job.limits(), job.hint()), stdin);
            }
        });
    }
}
