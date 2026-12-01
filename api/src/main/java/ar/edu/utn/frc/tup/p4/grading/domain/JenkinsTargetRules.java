package ar.edu.utn.frc.tup.p4.grading.domain;

import ar.edu.utn.frc.tup.p4.grading.domain.target.FieldError;
import java.net.URI;
import java.net.URISyntaxException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * Registration rules of a {@code JENKINS} pipeline target (HU-5.6-T14).
 * Column mapping: {@code base_url} holds the controller URL and
 * {@code workflow} the full job name; {@code ref} is the fixed value
 * {@code -} and is not validated here.
 */
public final class JenkinsTargetRules {

    /** Code of an unusable controller URL. */
    public static final String URL_INVALID = "JENKINS_URL_INVALID";
    /** Code of an unusable job name. */
    public static final String JOB_INVALID = "JENKINS_JOB_INVALID";
    /** Code of a missing credential reference. */
    public static final String CREDENTIAL_REQUIRED = "CREDENTIAL_REF_REQUIRED";
    /** Code of a host that is not in the allowed list. */
    public static final String HOST_NOT_ALLOWED = "JENKINS_HOST_NOT_ALLOWED";

    /** Field name of the URL in the admin API. */
    private static final String URL_FIELD = "base_url";
    /** Same job names as {@code app.jenkins.job-name}: segments of up to 60 characters. */
    private static final Pattern JOB_NAME = Pattern.compile("^[A-Za-z0-9._-]{1,60}(/[A-Za-z0-9._-]{1,60})*$");
    /** Column width of jenkins_job. */
    private static final int MAX_JOB_NAME = 60;
    /** Column width of base_url. */
    private static final int MAX_BASE_URL = 300;

    /** Lower-case hosts that may receive the credentials. */
    private final Set<String> allowedHosts;
    /** Whether an http:// URL is accepted. */
    private final boolean allowInsecureHttp;

    /**
     * @param hosts hosts that may receive the credentials, compared ignoring case
     * @param insecureHttp accept an http:// URL
     */
    public JenkinsTargetRules(final Set<String> hosts, final boolean insecureHttp) {
        this.allowedHosts = hosts == null ? Set.of() : hosts.stream()
                .filter(Objects::nonNull)
                .map(h -> h.toLowerCase(Locale.ROOT))
                .collect(Collectors.toSet());
        this.allowInsecureHttp = insecureHttp;
    }

    /**
     * Validates the Jenkins attributes of a target, reporting every problem.
     * @param baseUrl controller URL
     * @param workflow full job name
     * @param ref unused for Jenkins
     * @param credentialRef reference of the secret
     * @return the problems found, empty when valid
     */
    public List<FieldError> validate(final String baseUrl, final String workflow, final String ref,
                                     final String credentialRef) {
        final List<FieldError> errors = new ArrayList<>();
        final URI uri = parse(baseUrl);
        if (uri == null) {
            errors.add(new FieldError(URL_FIELD, URL_INVALID));
        } else if (!allowedHosts.contains(uri.getHost().toLowerCase(Locale.ROOT))) {
            errors.add(new FieldError(URL_FIELD, HOST_NOT_ALLOWED));
        }
        if (!validJob(workflow)) {
            errors.add(new FieldError("workflow", JOB_INVALID));
        }
        if (credentialRef == null || credentialRef.isBlank()) {
            errors.add(new FieldError("credential_ref", CREDENTIAL_REQUIRED));
        }
        return errors;
    }

    private URI parse(final String value) {
        if (value == null || value.isBlank() || value.length() > MAX_BASE_URL) {
            return null;
        }
        final URI uri;
        try {
            uri = new URI(value);
        } catch (URISyntaxException e) {
            return null;
        }
        final String scheme = uri.getScheme();
        final boolean schemeOk = "https".equals(scheme) || allowInsecureHttp && "http".equals(scheme);
        final boolean shapeOk = uri.getHost() != null && uri.getUserInfo() == null && uri.getQuery() == null
                && uri.getFragment() == null;
        return schemeOk && shapeOk ? uri : null;
    }

    private static boolean validJob(final String name) {
        if (name == null || name.length() > MAX_JOB_NAME || !JOB_NAME.matcher(name).matches()) {
            return false;
        }
        for (final String segment : name.split("/")) {
            if (".".equals(segment) || "..".equals(segment)) {
                return false;
            }
        }
        return true;
    }
}
