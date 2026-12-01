package ar.edu.utn.frc.tup.p4.agent;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ar.edu.utn.frc.tup.p4.agent.config.AgentConfigException;
import ar.edu.utn.frc.tup.p4.agent.credential.GitHubActionsCredentialProvider;
import ar.edu.utn.frc.tup.p4.agent.credential.JobTokenCredentialProvider;
import java.util.HashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** The environment picks exactly one source of tokens. */
class AgentTest {

    private static final String JOB_TOKEN = "eyJhbGciOiJSUzI1NiJ9.eyJqb2IiOiJqb2ItMSJ9.c2lnbmF0dXJl";
    private static final String REQUEST_TOKEN = "super-secret-request-token";

    private static Map<String, String> baseEnv() {
        Map<String, String> env = new HashMap<>();
        env.put("GRADER_JOB_ID", "job-1");
        env.put("GRADER_API_BASE_URL", "https://gw.example.org/api/sandbox/public");
        return env;
    }

    private static Map<String, String> withJobToken(Map<String, String> env) {
        env.put("GRADER_JOB_TOKEN", JOB_TOKEN);
        return env;
    }

    private static Map<String, String> withOidc(Map<String, String> env) {
        env.put("ACTIONS_ID_TOKEN_REQUEST_URL", "https://actions.example.org/token?api-version=2.0");
        env.put("ACTIONS_ID_TOKEN_REQUEST_TOKEN", REQUEST_TOKEN);
        return env;
    }

    @Test
    void aJobTokenAloneSelectsThePerJobProvider() throws Exception {
        Agent agent = Agent.fromEnvironment(withJobToken(baseEnv())::get);

        assertThat(agent.credentials()).isInstanceOf(JobTokenCredentialProvider.class);
    }

    @Test
    void theActionsVariablesAloneSelectTheOidcProvider() throws Exception {
        Agent agent = Agent.fromEnvironment(withOidc(baseEnv())::get);

        assertThat(agent.credentials()).isInstanceOf(GitHubActionsCredentialProvider.class);
    }

    @Test
    void bothSourcesAreMutuallyExclusive() {
        Map<String, String> env = withOidc(withJobToken(baseEnv()));

        assertThatThrownBy(() -> Agent.fromEnvironment(env::get)).isInstanceOf(AgentConfigException.class)
                .hasMessageContaining("mutually exclusive").message().doesNotContain(JOB_TOKEN, REQUEST_TOKEN);
    }

    @Test
    void oneActionsVariableWithTheJobTokenIsAlsoBoth() {
        Map<String, String> env = withJobToken(baseEnv());
        env.put("ACTIONS_ID_TOKEN_REQUEST_TOKEN", REQUEST_TOKEN);

        assertThatThrownBy(() -> Agent.fromEnvironment(env::get)).isInstanceOf(AgentConfigException.class)
                .hasMessageContaining("mutually exclusive");
    }

    @Test
    void theActionsUrlAloneWithTheJobTokenIsAlsoBoth() {
        Map<String, String> env = withJobToken(baseEnv());
        env.put("ACTIONS_ID_TOKEN_REQUEST_URL", "https://actions.example.org/token?api-version=2.0");

        assertThatThrownBy(() -> Agent.fromEnvironment(env::get)).isInstanceOf(AgentConfigException.class)
                .hasMessageContaining("mutually exclusive");
    }

    @Test
    void blankActionsVariablesDoNotCountAsAnOidcSource() throws Exception {
        Map<String, String> env = withJobToken(baseEnv());
        env.put("ACTIONS_ID_TOKEN_REQUEST_URL", "");
        env.put("ACTIONS_ID_TOKEN_REQUEST_TOKEN", "  ");

        Agent agent = Agent.fromEnvironment(env::get);

        assertThat(agent.credentials()).isInstanceOf(JobTokenCredentialProvider.class);
    }

    @Test
    void neitherSourceKeepsTodaysError() {
        assertThatThrownBy(() -> Agent.fromEnvironment(baseEnv()::get)).isInstanceOf(AgentConfigException.class)
                .hasMessage("ACTIONS_ID_TOKEN_REQUEST_URL is not set or is blank");
    }

    @Test
    void anInvalidJobTokenIsNotEchoed() {
        Map<String, String> env = baseEnv();
        env.put("GRADER_JOB_TOKEN", "CANARY-not-a-jwt");

        assertThatThrownBy(() -> Agent.fromEnvironment(env::get)).isInstanceOf(AgentConfigException.class)
                .hasMessage("GRADER_JOB_TOKEN is not a JWT");
    }
}
