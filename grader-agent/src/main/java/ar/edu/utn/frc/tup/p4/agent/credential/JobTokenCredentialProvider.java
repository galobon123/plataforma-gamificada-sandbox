package ar.edu.utn.frc.tup.p4.agent.credential;

import ar.edu.utn.frc.tup.p4.agent.config.AgentConfigException;
import ar.edu.utn.frc.tup.p4.agent.config.Environment;
import java.util.function.Function;
import java.util.regex.Pattern;

/** Hands out the per-job token Jenkins passes masked; never renewed. */
public final class JobTokenCredentialProvider implements CredentialProvider {

    /** Variable with the per-job token. */
    public static final String TOKEN_VARIABLE = "GRADER_JOB_TOKEN";
    /** Three base64url segments: header, payload and signature. */
    private static final Pattern JWT_SHAPE =
            Pattern.compile("^[A-Za-z0-9_-]{1,512}\\.[A-Za-z0-9_-]{1,1024}\\.[A-Za-z0-9_-]{1,256}$");
    /** Longest token accepted, in characters. */
    private static final int MAX_LENGTH = 2048;

    /** The token handed out on every call. */
    private final BearerToken jobToken;

    private JobTokenCredentialProvider(BearerToken token) {
        this.jobToken = token;
    }

    /**
     * Builds the provider from the token in the environment.
     *
     * @param env the environment, by variable name
     * @return the provider
     * @throws AgentConfigException if the token is missing or is not shaped like a JWT
     */
    public static JobTokenCredentialProvider fromEnvironment(Function<String, String> env)
            throws AgentConfigException {
        String value = Environment.required(env, TOKEN_VARIABLE);
        // The message never quotes the value: it is a secret.
        if (value.length() > MAX_LENGTH || !JWT_SHAPE.matcher(value).matches()) {
            throw new AgentConfigException(TOKEN_VARIABLE + " is not a JWT");
        }
        return new JobTokenCredentialProvider(new BearerToken(value));
    }

    @Override
    public BearerToken token() {
        return jobToken;
    }
}
