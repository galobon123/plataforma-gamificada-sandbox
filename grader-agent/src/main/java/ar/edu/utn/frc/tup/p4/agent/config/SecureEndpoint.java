package ar.edu.utn.frc.tup.p4.agent.config;

import java.net.URI;
import java.net.URISyntaxException;
import java.util.Locale;
import java.util.Optional;
import java.util.regex.Pattern;

/** Parses a URL the agent will call: https, or http only on loopback. */
public final class SecureEndpoint {

    /** Hosts where plain http is accepted (the in-job mock Sandbox). */
    private static final Pattern LOOPBACK_HOST = Pattern.compile("localhost|127(\\.\\d{1,3}){3}|\\[::1]");

    private SecureEndpoint() {
    }

    /**
     * Parses and checks the URL; the message never echoes the value.
     *
     * @param raw      the text to parse
     * @param variable the variable it came from, for the message
     * @return the absolute URI, without userinfo or fragment
     * @throws AgentConfigException if it is not an acceptable endpoint
     */
    public static URI parse(String raw, String variable) throws AgentConfigException {
        URI uri = syntax(raw).orElseThrow(() -> new AgentConfigException(variable + " is not a valid URL"));
        String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
        String host = uri.getHost() == null ? "" : uri.getHost().toLowerCase(Locale.ROOT);
        boolean schemeOk = "https".equals(scheme) || "http".equals(scheme) && LOOPBACK_HOST.matcher(host).matches();
        if (host.isEmpty() || !schemeOk) {
            throw new AgentConfigException(variable + " must be an absolute https URL (http only for loopback hosts)");
        }
        if (uri.getRawUserInfo() != null || uri.getRawFragment() != null) {
            throw new AgentConfigException(variable + " must not contain user info or a fragment");
        }
        return uri;
    }

    private static Optional<URI> syntax(String raw) {
        try {
            return Optional.of(new URI(raw));
        } catch (URISyntaxException e) {
            // The exception message quotes the input, which may hold secrets.
            return Optional.empty();
        }
    }
}
