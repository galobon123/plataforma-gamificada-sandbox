package ar.edu.utn.frc.tup.p4.grading.adapter.github;

import java.net.URI;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Settings for the repository-scoped installation token endpoint in Practical.
 * Service credentials and their tenant-aware cache are owned by authz-starter.
 *
 * @param enabled whether the M2M credential is the active GitHub source
 * @param gatewayUrl API Gateway base URL
 * @param audience destination service id, {@code practical-challenge-service}
 * @param scope scope requested for the installation token endpoint
 * @param installationTokenPath Practical installation token path
 * @param timeoutMs connect and request timeout, in milliseconds
 * @param allowInsecureHttp accept an http:// gateway URL
 */
@ConfigurationProperties(prefix = "app.github.practical")
public record PracticalGitHubTokenProperties(
        @DefaultValue("false") boolean enabled,
        String gatewayUrl,
        @DefaultValue("practical-challenge-service") String audience,
        String scope,
        @DefaultValue("/api/practical-challenge/workspace/github/installation-tokens")
        String installationTokenPath,
        @DefaultValue("10000") long timeoutMs,
        @DefaultValue("false") boolean allowInsecureHttp) {

    /** Rejects missing or invalid settings when the M2M source is active. */
    public PracticalGitHubTokenProperties {
        if (gatewayUrl != null && !gatewayUrl.isBlank()) {
            requireNoUserInfo(gatewayUrl);
        }
        if (enabled) {
            requireText(gatewayUrl, "app.github.practical.gateway-url");
            requireText(audience, "app.github.practical.audience");
            requireText(scope, "app.github.practical.scope");
            requireText(installationTokenPath, "app.github.practical.installation-token-path");
            if (timeoutMs <= 0) {
                throw new IllegalArgumentException("app.github.practical.timeout-ms must be positive");
            }
            requireGatewayUrl(gatewayUrl, allowInsecureHttp);
            requireSafeInstallationPath(installationTokenPath);
        }
    }

    /**
     * Resolves the configured installation-token endpoint on the gateway origin.
     *
     * @return the resolved endpoint URI
     */
    URI installationTokenUri() {
        final URI base = baseUriOf(gatewayUrl);
        if (base.getUserInfo() != null) {
            throw new IllegalArgumentException("gatewayUrl must not carry user info");
        }
        final String path = installationTokenPath();
        if (path == null || !path.startsWith("/") || path.startsWith("//")) {
            throw new IllegalArgumentException("installation token path must be same-origin and absolute");
        }
        final URI candidate;
        try {
            candidate = URI.create(path);
        } catch (final IllegalArgumentException ex) {
            throw new IllegalArgumentException("installation token path is invalid", ex);
        }
        if (candidate.isAbsolute() || candidate.getRawAuthority() != null
                || candidate.getRawQuery() != null || candidate.getRawFragment() != null) {
            throw new IllegalArgumentException("installation token path must be same-origin path only");
        }
        final URI resolved = base.resolve(path.substring(1));
        if (!sameOrigin(base, resolved)) {
            throw new IllegalArgumentException("installation token path must resolve to the gateway origin");
        }
        return resolved;
    }

    /** Redacted on purpose: never exposes the client secret or gateway credentials. */
    @Override
    public String toString() {
        return "PracticalGitHubTokenProperties[enabled=" + enabled
                + ", gatewayUrl=<configured>"
                + ", audience=" + audience
                + ", scope=" + scope
                + ", installationTokenPath=" + installationTokenPath
                + ", timeoutMs=" + timeoutMs
                + ", allowInsecureHttp=" + allowInsecureHttp + "]";
    }

    private static void requireText(final String value, final String property) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(property + " must not be blank");
        }
    }

    @SuppressWarnings({"PMD.AvoidLosingExceptionInformation", "PMD.PreserveStackTrace"})
    private static void requireNoUserInfo(final String value) {
        try {
            if (URI.create(value.trim()).getUserInfo() != null) {
                throw new IllegalArgumentException(
                        "app.github.practical.gateway-url must not carry user info");
            }
        } catch (final IllegalArgumentException ex) {
            if (ex.getMessage() != null && ex.getMessage().contains("must not carry user info")) {
                throw ex;
            }
            throw new IllegalArgumentException("app.github.practical.gateway-url is invalid");
        }
    }

    private static void requireSafeInstallationPath(final String path) {
        if (!path.startsWith("/") || path.startsWith("//")) {
            throw new IllegalArgumentException(
                    "app.github.practical.installation-token-path must be an absolute same-origin path");
        }
        final URI uri;
        try {
            uri = URI.create(path);
        } catch (final IllegalArgumentException ex) {
            throw new IllegalArgumentException(
                    "app.github.practical.installation-token-path is invalid", ex);
        }
        if (uri.isAbsolute() || uri.getRawAuthority() != null || uri.getRawUserInfo() != null
                || uri.getRawQuery() != null || uri.getRawFragment() != null) {
            throw new IllegalArgumentException(
                    "app.github.practical.installation-token-path must not carry a scheme, "
                            + "authority, query or fragment");
        }
    }

    private static URI baseUriOf(final String value) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException("gatewayUrl must not be blank");
        }
        final String base = value.endsWith("/") ? value : value + "/";
        try {
            return URI.create(base);
        } catch (final IllegalArgumentException ex) {
            throw new IllegalArgumentException("gatewayUrl is invalid", ex);
        }
    }

    private static boolean sameOrigin(final URI first, final URI second) {
        return first.getScheme() != null && first.getScheme().equalsIgnoreCase(second.getScheme())
                && first.getHost() != null && first.getHost().equalsIgnoreCase(second.getHost())
                && first.getPort() == second.getPort();
    }

    private static void requireGatewayUrl(final String value, final boolean allowInsecure) {
        final URI uri;
        try {
            uri = URI.create(value.trim());
        } catch (final IllegalArgumentException ex) {
            throw new IllegalArgumentException("app.github.practical.gateway-url is invalid", ex);
        }
        final String scheme = uri.getScheme();
        if (scheme == null || (!"http".equalsIgnoreCase(scheme) && !"https".equalsIgnoreCase(scheme))) {
            throw new IllegalArgumentException(
                    "app.github.practical.gateway-url must be an http(s) URL");
        }
        if ("http".equalsIgnoreCase(scheme) && !allowInsecure) {
            throw new IllegalArgumentException("app.github.practical.gateway-url must use https unless "
                    + "app.github.practical.allow-insecure-http is true");
        }
        if (uri.getHost() == null || uri.getRawUserInfo() != null
                || uri.getRawQuery() != null || uri.getRawFragment() != null) {
            throw new IllegalArgumentException(
                    "app.github.practical.gateway-url must be an absolute URL without user info, "
                            + "query or fragment");
        }
    }
}
