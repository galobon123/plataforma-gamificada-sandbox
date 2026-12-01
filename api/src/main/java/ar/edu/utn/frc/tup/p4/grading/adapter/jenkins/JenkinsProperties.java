package ar.edu.utn.frc.tup.p4.grading.adapter.jenkins;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

import java.net.URI;
import java.net.URISyntaxException;
import java.util.regex.Pattern;

/**
 * Jenkins settings, only bound when {@code app.jenkins.enabled=true}.
 * @param baseUrl Jenkins root URL
 * @param jobName job name, one path segment per folder (a/b)
 * @param user Jenkins user of the API token
 * @param apiToken Jenkins API token, a secret
 * @param allowInsecureHttp accept an http:// base URL
 */
@ConfigurationProperties(prefix = "app.jenkins")
public record JenkinsProperties(
        String baseUrl,
        @DefaultValue("grade") String jobName,
        String user,
        String apiToken,
        boolean allowInsecureHttp) {

    /** Property prefix used in error messages. */
    private static final String PREFIX = "app.jenkins.";
    /** Name of the base URL property. */
    private static final String BASE_URL = "base-url";
    /** Allowed job names: path segments of up to 60 characters. */
    private static final Pattern JOB_NAME = Pattern.compile("^[A-Za-z0-9._-]{1,60}(/[A-Za-z0-9._-]{1,60})*$");
    /** Column width of jenkins_job. */
    private static final int MAX_JOB_NAME = 60;
    /** Column width of base_url. */
    private static final int MAX_BASE_URL = 300;

    /**
     * Validates the settings and drops the trailing slashes of the base URL.
     */
    public JenkinsProperties {
        baseUrl = validBaseUrl(baseUrl, allowInsecureHttp);
        require(jobName != null && jobName.length() <= MAX_JOB_NAME && JOB_NAME.matcher(jobName).matches()
                && !hasDotSegment(jobName), "job-name",
                "must match " + JOB_NAME.pattern() + ", have at most 60 characters and no . or .. segment");
        require(user != null && !user.isBlank() && user.indexOf(':') < 0, "user",
                "is required and cannot contain a colon (RFC 7617)");
        require(apiToken != null && !apiToken.isBlank(), "api-token", "is required");
    }

    private static String validBaseUrl(final String value, final boolean insecure) {
        require(value != null && !value.isBlank() && value.length() <= MAX_BASE_URL, BASE_URL,
                "is required and has at most 300 characters");
        final URI uri;
        try {
            uri = new URI(value);
        } catch (URISyntaxException e) {
            throw new IllegalArgumentException(PREFIX + "base-url is not a valid URL", e);
        }
        final String scheme = uri.getScheme();
        require("https".equals(scheme) || "http".equals(scheme), BASE_URL, "must be an absolute http(s) URL");
        require(uri.getAuthority() != null && !uri.getAuthority().isBlank(),
                BASE_URL, "must have a host");
        require(uri.getQuery() == null && uri.getFragment() == null, BASE_URL,
                "must not have a query or a fragment");
        require(insecure || "https".equals(scheme), "allow-insecure-http",
                "must be true to use an http:// base-url");
        return value.replaceAll("/+$", "");
    }

    private static boolean hasDotSegment(final String name) {
        for (final String segment : name.split("/")) {
            if (".".equals(segment) || "..".equals(segment)) {
                return true;
            }
        }
        return false;
    }

    private static void require(final boolean condition, final String property, final String problem) {
        if (!condition) {
            throw new IllegalArgumentException(PREFIX + property + " " + problem);
        }
    }

    /** @return string representation excluding the token */
    @Override
    public String toString() {
        return "JenkinsProperties{baseUrl='" + baseUrl + "', jobName='" + jobName + "', user='" + user
                + "', apiToken='***', allowInsecureHttp=" + allowInsecureHttp + '}';
    }
}
