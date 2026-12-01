package ar.edu.utn.frc.tup.p4.security.agent.oidc;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.OutputStream;
import java.math.BigInteger;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.NoSuchAlgorithmException;
import java.security.PublicKey;
import java.security.interfaces.RSAPublicKey;
import java.util.Base64;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class GitHubJwksClientTest {

    @Test
    @DisplayName("Parsea correctamente un JSON de JWKS con claves RSA estándar de GitHub OIDC")
    void parsesValidJwksJsonWithRsaKeys() throws NoSuchAlgorithmException {
        final KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
        generator.initialize(2048);
        final KeyPair keyPair = generator.generateKeyPair();
        final RSAPublicKey rsaPublicKey = (RSAPublicKey) keyPair.getPublic();

        final String nBase64Url = Base64.getUrlEncoder().withoutPadding().encodeToString(toUnsignedByteArray(rsaPublicKey.getModulus()));
        final String eBase64Url = Base64.getUrlEncoder().withoutPadding().encodeToString(toUnsignedByteArray(rsaPublicKey.getPublicExponent()));

        final String jwksJson = String.format("""
                {
                  "keys": [
                    {
                      "kty": "RSA",
                      "kid": "github-key-1",
                      "use": "sig",
                      "alg": "RS256",
                      "n": "%s",
                      "e": "%s"
                    }
                  ]
                }
                """, nBase64Url, eBase64Url);

        final GitHubJwksClient client = new GitHubJwksClient(URI.create("https://example.com/jwks"), url -> jwksJson);

        final Map<String, PublicKey> keys = client.fetchKeys();

        assertThat(keys).containsKey("github-key-1");
        final PublicKey parsedKey = keys.get("github-key-1");
        assertThat(parsedKey).isInstanceOf(RSAPublicKey.class);
        final RSAPublicKey parsedRsaKey = (RSAPublicKey) parsedKey;
        assertThat(parsedRsaKey.getModulus()).isEqualTo(rsaPublicKey.getModulus());
        assertThat(parsedRsaKey.getPublicExponent()).isEqualTo(rsaPublicKey.getPublicExponent());
    }

    @Test
    @DisplayName("Ignora claves no RSA o incompletas en el set de JWKS")
    void ignoresNonRsaOrIncompleteKeys() {
        final String jwksJson = """
                {
                  "keys": [
                    {
                      "kty": "EC",
                      "kid": "ec-key-1",
                      "crv": "P-256"
                    },
                    {
                      "kty": "RSA",
                      "kid": "rsa-incomplete-key",
                      "n": "abc"
                    }
                  ]
                }
                """;

        final GitHubJwksClient client = new GitHubJwksClient(URI.create("https://example.com/jwks"), url -> jwksJson);

        final Map<String, PublicKey> keys = client.fetchKeys();

        assertThat(keys).isEmpty();
    }

    @Test
    @DisplayName("Ignora claves RSA con tamaño de clave inseguro (< 2048 bits)")
    void ignoresRsaKeysWithInsufficientKeySize() throws NoSuchAlgorithmException {
        final KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
        generator.initialize(1024);
        final KeyPair weakKeyPair = generator.generateKeyPair();
        final RSAPublicKey weakRsaKey = (RSAPublicKey) weakKeyPair.getPublic();

        final String nBase64Url = Base64.getUrlEncoder().withoutPadding().encodeToString(toUnsignedByteArray(weakRsaKey.getModulus()));
        final String eBase64Url = Base64.getUrlEncoder().withoutPadding().encodeToString(toUnsignedByteArray(weakRsaKey.getPublicExponent()));

        final String jwksJson = String.format("""
                {
                  "keys": [
                    {
                      "kty": "RSA",
                      "kid": "weak-key-1024",
                      "use": "sig",
                      "alg": "RS256",
                      "n": "%s",
                      "e": "%s"
                    }
                  ]
                }
                """, nBase64Url, eBase64Url);

        final GitHubJwksClient client = new GitHubJwksClient(URI.create("https://example.com/jwks"), url -> jwksJson);

        final Map<String, PublicKey> keys = client.fetchKeys();

        assertThat(keys).doesNotContainKey("weak-key-1024");
    }

    @Test
    @DisplayName("Ignora claves con use diferente de sig o alg diferente de RS256")
    void ignoresKeysWithNonSignatureUseOrNonRs256Alg() throws NoSuchAlgorithmException {
        final KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
        generator.initialize(2048);
        final KeyPair keyPair = generator.generateKeyPair();
        final RSAPublicKey rsaKey = (RSAPublicKey) keyPair.getPublic();

        final String nBase64Url = Base64.getUrlEncoder().withoutPadding().encodeToString(toUnsignedByteArray(rsaKey.getModulus()));
        final String eBase64Url = Base64.getUrlEncoder().withoutPadding().encodeToString(toUnsignedByteArray(rsaKey.getPublicExponent()));

        final String jwksJson = String.format("""
                {
                  "keys": [
                    {
                      "kty": "RSA",
                      "kid": "enc-key",
                      "use": "enc",
                      "alg": "RS256",
                      "n": "%s",
                      "e": "%s"
                    },
                    {
                      "kty": "RSA",
                      "kid": "es256-key",
                      "use": "sig",
                      "alg": "ES256",
                      "n": "%s",
                      "e": "%s"
                    }
                  ]
                }
                """, nBase64Url, eBase64Url, nBase64Url, eBase64Url);

        final GitHubJwksClient client = new GitHubJwksClient(URI.create("https://example.com/jwks"), url -> jwksJson);

        final Map<String, PublicKey> keys = client.fetchKeys();

        assertThat(keys).isEmpty();
    }

    @Test
    @DisplayName("Maneja kids duplicados en el mismo payload sin lanzar error")
    void handlesDuplicateKidsInPayload() throws NoSuchAlgorithmException {
        final KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
        generator.initialize(2048);
        final KeyPair keyPair1 = generator.generateKeyPair();
        final KeyPair keyPair2 = generator.generateKeyPair();

        final RSAPublicKey rsaKey1 = (RSAPublicKey) keyPair1.getPublic();
        final RSAPublicKey rsaKey2 = (RSAPublicKey) keyPair2.getPublic();

        final String n1 = Base64.getUrlEncoder().withoutPadding().encodeToString(toUnsignedByteArray(rsaKey1.getModulus()));
        final String e1 = Base64.getUrlEncoder().withoutPadding().encodeToString(toUnsignedByteArray(rsaKey1.getPublicExponent()));
        final String n2 = Base64.getUrlEncoder().withoutPadding().encodeToString(toUnsignedByteArray(rsaKey2.getModulus()));
        final String e2 = Base64.getUrlEncoder().withoutPadding().encodeToString(toUnsignedByteArray(rsaKey2.getPublicExponent()));

        final String jwksJson = String.format("""
                {
                  "keys": [
                    {
                      "kty": "RSA",
                      "kid": "dup-kid",
                      "use": "sig",
                      "alg": "RS256",
                      "n": "%s",
                      "e": "%s"
                    },
                    {
                      "kty": "RSA",
                      "kid": "dup-kid",
                      "use": "sig",
                      "alg": "RS256",
                      "n": "%s",
                      "e": "%s"
                    }
                  ]
                }
                """, n1, e1, n2, e2);

        final GitHubJwksClient client = new GitHubJwksClient(URI.create("https://example.com/jwks"), url -> jwksJson);

        final Map<String, PublicKey> keys = client.fetchKeys();

        assertThat(keys).containsKey("dup-kid");
        assertThat(((RSAPublicKey) keys.get("dup-kid")).getModulus()).isEqualTo(rsaKey2.getModulus());
    }

    @Test
    @DisplayName("Lanza excepción si el JSON de JWKS es inválido o no contiene arreglo 'keys'")
    void throwsExceptionWhenJsonIsMalformed() {
        final GitHubJwksClient client = new GitHubJwksClient(URI.create("https://example.com/jwks"), url -> "not a json");

        assertThatThrownBy(client::fetchKeys)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("JWKS");
    }

    @Test
    @DisplayName("Lector HTTP por defecto descarga y parsea correctamente sobre HTTP real")
    void defaultHttpReaderFetchesAndParsesValidJwks() throws Exception {
        final KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
        generator.initialize(2048);
        final KeyPair keyPair = generator.generateKeyPair();
        final RSAPublicKey rsaPublicKey = (RSAPublicKey) keyPair.getPublic();

        final String nBase64Url = Base64.getUrlEncoder().withoutPadding().encodeToString(toUnsignedByteArray(rsaPublicKey.getModulus()));
        final String eBase64Url = Base64.getUrlEncoder().withoutPadding().encodeToString(toUnsignedByteArray(rsaPublicKey.getPublicExponent()));

        final String jwksJson = String.format("""
                {
                  "keys": [
                    {
                      "kty": "RSA",
                      "kid": "http-key-1",
                      "use": "sig",
                      "alg": "RS256",
                      "n": "%s",
                      "e": "%s"
                    }
                  ]
                }
                """, nBase64Url, eBase64Url);

        final HttpServer server = HttpServer.create(new InetSocketAddress(0), 0);
        server.createContext("/jwks", exchange -> {
            final byte[] responseBytes = jwksJson.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, responseBytes.length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(responseBytes);
            }
        });
        server.start();

        try {
            final int port = server.getAddress().getPort();
            final GitHubJwksClient client = new GitHubJwksClient(URI.create("http://localhost:" + port + "/jwks"));
            final Map<String, PublicKey> keys = client.fetchKeys();
            assertThat(keys).containsKey("http-key-1");
        } finally {
            server.stop(0);
        }
    }

    @Test
    @DisplayName("Lector HTTP por defecto falla limpiamente ante respuesta HTTP no-2xx")
    void defaultHttpReaderThrowsExceptionOnNon2xxResponse() throws Exception {
        final HttpServer server = HttpServer.create(new InetSocketAddress(0), 0);
        server.createContext("/jwks-404", exchange -> {
            final byte[] responseBytes = "Not Found".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(404, responseBytes.length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(responseBytes);
            }
        });
        server.start();

        try {
            final int port = server.getAddress().getPort();
            final GitHubJwksClient client = new GitHubJwksClient(URI.create("http://localhost:" + port + "/jwks-404"));
            assertThatThrownBy(client::fetchKeys)
                    .isInstanceOf(IllegalStateException.class)
                    .cause()
                    .isInstanceOf(IOException.class)
                    .hasMessageContaining("failed with status 404");
        } finally {
            server.stop(0);
        }
    }

    @Test
    @DisplayName("Lector HTTP por defecto rechaza payload que excede el tope de 512 KB")
    void defaultHttpReaderThrowsExceptionOnOversizedResponse() throws Exception {
        final HttpServer server = HttpServer.create(new InetSocketAddress(0), 0);
        server.createContext("/jwks-huge", exchange -> {
            final byte[] hugeBytes = new byte[600 * 1024];
            java.util.Arrays.fill(hugeBytes, (byte) 'A');
            exchange.sendResponseHeaders(200, hugeBytes.length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(hugeBytes);
            }
        });
        server.start();

        try {
            final int port = server.getAddress().getPort();
            final GitHubJwksClient client = new GitHubJwksClient(URI.create("http://localhost:" + port + "/jwks-huge"));
            assertThatThrownBy(client::fetchKeys)
                    .isInstanceOf(IllegalStateException.class)
                    .cause()
                    .isInstanceOf(IOException.class)
                    .hasMessageContaining("maximum size limit");
        } finally {
            server.stop(0);
        }
    }

    private static byte[] toUnsignedByteArray(final BigInteger bigInteger) {
        final byte[] bytes = bigInteger.toByteArray();
        if (bytes[0] == 0) {
            final byte[] unsignedBytes = new byte[bytes.length - 1];
            System.arraycopy(bytes, 1, unsignedBytes, 0, unsignedBytes.length);
            return unsignedBytes;
        }
        return bytes;
    }
}
