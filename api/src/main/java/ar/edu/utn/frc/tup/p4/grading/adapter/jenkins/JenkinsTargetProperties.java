package ar.edu.utn.frc.tup.p4.grading.adapter.jenkins;

import ar.edu.utn.frc.tup.p4.grading.domain.JenkinsTargetRules;
import java.net.URI;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Registration policy of JENKINS targets, bound even if the grader is off.
 *
 * @param baseUrl {@code app.jenkins.base-url}, its host is the default
 * @param allowedHosts hosts that may get credentials, empty: base-url host
 * @param allowInsecureHttp accept an http:// base URL
 */
@ConfigurationProperties(prefix = "app.jenkins")
public record JenkinsTargetProperties(String baseUrl, List<String> allowedHosts, boolean allowInsecureHttp) {

    /** @return the registration rules for these settings */
    public JenkinsTargetRules rules() {
        final Set<String> hosts = new HashSet<>();
        if (allowedHosts != null) {
            allowedHosts.stream().filter(h -> h != null && !h.isBlank()).forEach(hosts::add);
        }
        if (hosts.isEmpty() && baseUrl != null && !baseUrl.isBlank()) {
            final String host = hostOf(baseUrl.trim());
            if (host != null) {
                hosts.add(host);
            }
        }
        return new JenkinsTargetRules(hosts, allowInsecureHttp);
    }

    private static String hostOf(final String url) {
        try {
            return URI.create(url).getHost();
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("app.jenkins.base-url is not a valid URL", e);
        }
    }
}
