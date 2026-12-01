package ar.edu.utn.frc.tup.p4.agent;

import ar.edu.utn.frc.tup.p4.agent.api.GradingApi;
import ar.edu.utn.frc.tup.p4.agent.config.AgentConfig;
import ar.edu.utn.frc.tup.p4.agent.config.AgentConfigException;
import ar.edu.utn.frc.tup.p4.agent.credential.CredentialProvider;
import ar.edu.utn.frc.tup.p4.agent.credential.GitHubActionsCredentialProvider;
import ar.edu.utn.frc.tup.p4.agent.credential.JobTokenCredentialProvider;
import ar.edu.utn.frc.tup.p4.agent.run.ContainerRunner;
import java.nio.file.Path;
import java.util.function.Function;

/**
 * What the agent needs to grade one job.
 *
 * @param config      job id and API base URL
 * @param credentials source of a fresh token for each call
 */
public record Agent(AgentConfig config, CredentialProvider credentials) {

    /**
     * Wires the agent with the Jenkins job token or the Actions OIDC token.
     *
     * @param env the environment, by variable name
     * @return the agent
     * @throws AgentConfigException if incomplete or with both token sources
     */
    public static Agent fromEnvironment(Function<String, String> env) throws AgentConfigException {
        return new Agent(AgentConfig.fromEnvironment(env), credentials(env));
    }

    private static CredentialProvider credentials(Function<String, String> env) throws AgentConfigException {
        // Set, even if empty: the per-job provider then says it is blank.
        boolean jobToken = env.apply(JobTokenCredentialProvider.TOKEN_VARIABLE) != null;
        // Blank Actions variables are absent, as for Environment.required.
        boolean oidc = notBlank(env.apply(GitHubActionsCredentialProvider.REQUEST_URL_VARIABLE))
                || notBlank(env.apply(GitHubActionsCredentialProvider.REQUEST_TOKEN_VARIABLE));
        if (jobToken && oidc) {
            throw new AgentConfigException(JobTokenCredentialProvider.TOKEN_VARIABLE
                    + " and the ACTIONS_ID_TOKEN_REQUEST_* variables are mutually exclusive");
        }
        // With no job token, the Actions provider names what is missing.
        return jobToken ? JobTokenCredentialProvider.fromEnvironment(env)
                : GitHubActionsCredentialProvider.fromEnvironment(env);
    }

    private static boolean notBlank(String value) {
        return value != null && !value.isBlank();
    }

    /**
     * Builds the flow of the job.
     *
     * @param runner runs the runner container
     * @param work   existing folder where the run folder is created
     * @return the flow
     */
    public GradingFlow flow(ContainerRunner runner, Path work) {
        GradingApi api = GradingApi.create(config, credentials, GradingApi.DEFAULT_MAX_TARBALL_BYTES);
        return new GradingFlow(api, runner, work);
    }
}
