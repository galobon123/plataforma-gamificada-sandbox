package ar.edu.utn.frc.tup.p4.agent.config;

import java.net.URI;
import java.util.function.Function;
import java.util.regex.Pattern;

/**
 * What the agent receives from its environment; nothing sensitive travels here.
 *
 * @param jobId      the grading job, safe to put in a URL path
 * @param apiBaseUrl the public grading API, without trailing slash
 */
public record AgentConfig(String jobId, URI apiBaseUrl) {

    /** Variable with the job id. */
    public static final String JOB_ID_VARIABLE = "GRADER_JOB_ID";
    /** Variable with the base URL of the grading API. */
    public static final String API_BASE_URL_VARIABLE = "GRADER_API_BASE_URL";

    /** The job id goes into URL paths, so it is restricted. */
    private static final Pattern JOB_ID = Pattern.compile("[A-Za-z0-9_-]{1,64}");

    /**
     * Builds the configuration from an environment lookup.
     *
     * @param env the environment, by variable name
     * @return the validated configuration
     * @throws AgentConfigException if a variable is missing or invalid
     */
    public static AgentConfig fromEnvironment(Function<String, String> env) throws AgentConfigException {
        String jobId = Environment.required(env, JOB_ID_VARIABLE);
        if (!isValidJobId(jobId)) {
            throw new AgentConfigException(JOB_ID_VARIABLE + " must match [A-Za-z0-9_-]{1,64}");
        }
        String rawUrl = Environment.required(env, API_BASE_URL_VARIABLE);
        URI uri = SecureEndpoint.parse(rawUrl, API_BASE_URL_VARIABLE);
        if (uri.getRawQuery() != null || rawUrl.indexOf('?') >= 0) {
            throw new AgentConfigException(API_BASE_URL_VARIABLE + " must not contain a query");
        }
        return new AgentConfig(jobId, URI.create(stripTrailingSlashes(uri.toString())));
    }

    /**
     * Tells whether a job id is safe to put in a URL path.
     *
     * @param jobId the candidate, never null
     * @return true when it matches {@code [A-Za-z0-9_-]{1,64}}
     */
    public static boolean isValidJobId(String jobId) {
        return JOB_ID.matcher(jobId).matches();
    }

    private static String stripTrailingSlashes(String url) {
        int end = url.length();
        while (end > 0 && url.charAt(end - 1) == '/') {
            end--;
        }
        return url.substring(0, end);
    }
}
