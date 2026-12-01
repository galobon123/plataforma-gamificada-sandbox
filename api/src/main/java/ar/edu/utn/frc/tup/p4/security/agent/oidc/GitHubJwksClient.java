package ar.edu.utn.frc.tup.p4.security.agent.oidc;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.math.BigInteger;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.KeyFactory;
import java.security.NoSuchAlgorithmException;
import java.security.PublicKey;
import java.security.spec.InvalidKeySpecException;
import java.security.spec.RSAPublicKeySpec;
import java.time.Duration;
import java.util.Base64;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;

/**
 * Adapter that retrieves the JWKS JSON from a remote URI
 * and parses RSA public keys.
 */
public final class GitHubJwksClient implements JwksFetcher {

    /** Logger instance for JWKS client. */
    private static final Logger LOG = LoggerFactory.getLogger(GitHubJwksClient.class);

    /** Default request timeout (2 seconds), under the gateway's 3 s per-request limit. */
    private static final Duration DEFAULT_TIMEOUT = Duration.ofSeconds(2);
    /** Minimum allowed RSA modulus size in bits. */
    private static final int MIN_RSA_KEY_SIZE = 2048;
    /** Buffer size for streaming HTTP response body (4 KB). */
    private static final int STREAM_BUFFER_SIZE = 4096;
    /** HTTP Status 200 OK lower bound. */
    private static final int HTTP_OK = 200;
    /** HTTP Status 300 Redirection lower bound. */
    private static final int HTTP_REDIRECTION = 300;
    /** Expected key type for RSA keys in JWKS. */
    private static final String RSA_KEY_TYPE = "RSA";
    /** Expected key use for signatures. */
    private static final String SIGNATURE_USE = "sig";
    /** Expected signature algorithm. */
    private static final String RS256_ALG = "RS256";
    /** Shared HTTP client instance reused across calls to maintain connection pools. */
    private static final HttpClient SHARED_HTTP_CLIENT = HttpClient.newBuilder()
            .connectTimeout(DEFAULT_TIMEOUT)
            .build();
    /** Maximum allowable response body size in bytes (512 KB). */
    private static final int MAX_BODY_BYTES = 512 * 1024;
    /** Field name for the keys array. */
    private static final String KEYS_FIELD = "keys";
    /** Field name for key type. */
    private static final String KTY_FIELD = "kty";
    /** Field name for key use. */
    private static final String USE_FIELD = "use";
    /** Field name for algorithm. */
    private static final String ALG_FIELD = "alg";
    /** Field name for key ID. */
    private static final String KID_FIELD = "kid";
    /** Field name for RSA modulus. */
    private static final String N_FIELD = "n";
    /** Field name for RSA public exponent. */
    private static final String E_FIELD = "e";

    /** URI of the remote JWKS endpoint. */
    private final URI jwksUri;
    /** Function to read the raw JWKS string from a URI. */
    private final JwksHttpReader httpReader;
    /** Jackson JSON mapper. */
    private final ObjectMapper objectMapper;

    /**
     * @param targetUri the URI to fetch JWKS from
     */
    public GitHubJwksClient(final URI targetUri) {
        this(targetUri, createDefaultHttpReader(), new ObjectMapper());
    }

    /**
     * @param targetUri the URI to fetch JWKS from
     * @param reader the custom HTTP reader function
     */
    public GitHubJwksClient(final URI targetUri, final JwksHttpReader reader) {
        this(targetUri, reader, new ObjectMapper());
    }

    /**
     * @param targetUri the URI to fetch JWKS from
     * @param reader the custom HTTP reader function
     * @param mapper the Jackson mapper
     */
    public GitHubJwksClient(final URI targetUri, final JwksHttpReader reader, final ObjectMapper mapper) {
        this.jwksUri = Objects.requireNonNull(targetUri, "targetUri must not be null");
        this.httpReader = Objects.requireNonNull(reader, "reader must not be null");
        this.objectMapper = Objects.requireNonNull(mapper, "mapper must not be null");
    }

    @Override
    public Map<String, PublicKey> fetchKeys() {
        final String rawJson;
        try {
            rawJson = httpReader.read(jwksUri);
        } catch (final InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted while retrieving remote JWKS from: " + jwksUri, ex);
        } catch (final Exception ex) {
            throw new IllegalStateException("Failed to retrieve remote JWKS from: " + jwksUri, ex);
        }

        return parseJwks(rawJson);
    }

    private Map<String, PublicKey> parseJwks(final String rawJson) {
        final JsonNode rootNode;
        try {
            rootNode = objectMapper.readTree(rawJson);
        } catch (final IOException ex) {
            throw new IllegalStateException("Failed to parse JWKS JSON response", ex);
        }

        if (rootNode == null || !rootNode.has(KEYS_FIELD) || !rootNode.get(KEYS_FIELD).isArray()) {
            throw new IllegalStateException("Malformed JWKS response: missing 'keys' array");
        }

        final Map<String, PublicKey> result = new HashMap<>();
        final KeyFactory keyFactory;
        try {
            keyFactory = KeyFactory.getInstance("RSA");
        } catch (final NoSuchAlgorithmException ex) {
            throw new IllegalStateException("RSA algorithm not supported by runtime", ex);
        }

        for (final JsonNode keyNode : rootNode.get(KEYS_FIELD)) {
            final String kty = keyNode.path(KTY_FIELD).asText(null);
            final String use = keyNode.path(USE_FIELD).asText(null);
            final String alg = keyNode.path(ALG_FIELD).asText(null);
            final String kid = keyNode.path(KID_FIELD).asText(null);
            final String modulusStr = keyNode.path(N_FIELD).asText(null);
            final String exponentStr = keyNode.path(E_FIELD).asText(null);

            if (!isValidRsaKeyNode(kty, use, alg, kid, modulusStr, exponentStr)) {
                continue;
            }

            final PublicKey publicKey = parseRsaKey(keyFactory, modulusStr, exponentStr);
            if (publicKey != null) {
                final PublicKey previous = result.put(kid, publicKey);
                if (previous != null) {
                    LOG.warn("Duplicate key ID encountered in JWKS: {}", kid);
                }
            }
        }

        return Collections.unmodifiableMap(result);
    }

    private boolean isValidRsaKeyNode(final String kty, final String use, final String alg,
            final String kid, final String modulusStr, final String exponentStr) {
        if (!RSA_KEY_TYPE.equalsIgnoreCase(kty) || kid == null || modulusStr == null || exponentStr == null) {
            return false;
        }
        if (use != null && !SIGNATURE_USE.equalsIgnoreCase(use)) {
            return false;
        }
        return alg == null || RS256_ALG.equalsIgnoreCase(alg);
    }

    private PublicKey parseRsaKey(final KeyFactory keyFactory, final String modulusStr, final String exponentStr) {
        try {
            final BigInteger modulus = new BigInteger(1, Base64.getUrlDecoder().decode(modulusStr));
            final BigInteger exponent = new BigInteger(1, Base64.getUrlDecoder().decode(exponentStr));
            if (modulus.bitLength() < MIN_RSA_KEY_SIZE) {
                LOG.warn("Ignoring RSA key with insufficient key size (< {} bits)", MIN_RSA_KEY_SIZE);
                return null;
            }
            final RSAPublicKeySpec spec = new RSAPublicKeySpec(modulus, exponent);
            return keyFactory.generatePublic(spec);
        } catch (final IllegalArgumentException | InvalidKeySpecException ex) {
            return null;
        }
    }

    static JwksHttpReader createDefaultHttpReader() {
        return uri -> {
            final HttpRequest request = HttpRequest.newBuilder()
                    .uri(uri)
                    .timeout(DEFAULT_TIMEOUT)
                    .header("Accept", "application/json")
                    .GET()
                    .build();
            final HttpResponse<InputStream> response = SHARED_HTTP_CLIENT.send(
                    request, HttpResponse.BodyHandlers.ofInputStream());
            try (InputStream inputStream = response.body()) {
                if (response.statusCode() < HTTP_OK || response.statusCode() >= HTTP_REDIRECTION) {
                    throw new IOException("HTTP request to " + uri + " failed with status " + response.statusCode());
                }
                try (ByteArrayOutputStream outputStream = new ByteArrayOutputStream()) {
                    final byte[] buffer = new byte[STREAM_BUFFER_SIZE];
                    int totalBytes = 0;
                    int readBytes = inputStream.read(buffer);
                    while (readBytes != -1) {
                        totalBytes += readBytes;
                        if (totalBytes > MAX_BODY_BYTES) {
                            throw new IOException("JWKS response exceeded maximum size limit of "
                                    + MAX_BODY_BYTES + " bytes");
                        }
                        outputStream.write(buffer, 0, readBytes);
                        readBytes = inputStream.read(buffer);
                    }
                    return outputStream.toString(StandardCharsets.UTF_8);
                }
            }
        };
    }

    /**
     * Functional interface for fetching raw string content from a URI.
     */
    @FunctionalInterface
    public interface JwksHttpReader {
        /**
         * @param uri the target URI
         * @return the raw response body
         * @throws IOException if an I/O error occurs
         * @throws InterruptedException if the operation is interrupted
         */
        String read(URI uri) throws IOException, InterruptedException;
    }
}
