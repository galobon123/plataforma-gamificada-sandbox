package ar.edu.utn.frc.tup.p4;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Properties;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Validates that all Dockerfiles building components with Maven use the exact same Maven version,
 * base image tag, and immutable sha256 digest as declared in the Maven wrapper.
 * Prevents version drift across Docker builds and local/CI builds.
 */
class MavenVersionConventionsTest {

    /** Resolves repository root whether running from root or from a module subdirectory. */
    private static final Path REPO_ROOT = Stream.of(".", "..")
            .map(Path::of)
            .filter(p -> Files.exists(p.resolve(".mvn/wrapper/maven-wrapper.properties")))
            .findFirst()
            .orElseThrow(() -> new IllegalStateException("Repository root with .mvn/wrapper could not be found"));

    private static final Path WRAPPER_PROPERTIES = REPO_ROOT.resolve(".mvn/wrapper/maven-wrapper.properties");

    private static final List<Path> DOCKERFILES = List.of(
            REPO_ROOT.resolve("api/Dockerfile"),
            REPO_ROOT.resolve("grader-agent/Dockerfile"),
            REPO_ROOT.resolve("images/java21-runner/Dockerfile")
    );

    private static final Pattern WRAPPER_URL_VERSION_PATTERN = Pattern.compile("apache-maven-([0-9]+\\.[0-9]+\\.[0-9]+)");

    private static final Pattern DOCKERFILE_FROM_MAVEN_PATTERN = Pattern.compile(
            "^\\s*FROM\\s+(maven:([^@\\s]+)@sha256:([a-fA-F0-9]{64}))(?:\\s+AS\\s+\\S+)?\\s*$",
            Pattern.CASE_INSENSITIVE
    );

    private static final Pattern SHA256_PATTERN = Pattern.compile("^[a-fA-F0-9]{64}$");

    /** Record describing the parsed Maven image declaration in a Dockerfile. */
    record MavenImageSpec(String fullImageRef, String tag, String mavenVersion, String sha256Digest) {
    }

    // ---------------------------------------------------------------------------------------------
    // Integration / Convention Tests on live repository files
    // ---------------------------------------------------------------------------------------------

    @Test
    @DisplayName("Wrapper and all Dockerfiles must declare and resolve existing files")
    void allTargetFilesMustExistInRepository() {
        assertThat(WRAPPER_PROPERTIES).exists().isRegularFile();
        for (final Path dockerfile : DOCKERFILES) {
            assertThat(dockerfile).as("Dockerfile path: %s", dockerfile).exists().isRegularFile();
        }
    }

    @Test
    @DisplayName("All Dockerfiles must use the exact same Maven version as declared in the wrapper")
    void repoDockerfilesMustMatchMavenWrapperVersion() throws IOException {
        final String wrapperVersion = extractMavenVersionFromWrapper(WRAPPER_PROPERTIES);
        assertThat(wrapperVersion).isNotBlank();

        for (final Path dockerfile : DOCKERFILES) {
            final MavenImageSpec spec = parseMavenImageSpecFromDockerfile(dockerfile);
            assertThat(spec.mavenVersion())
                    .as("Maven version in %s must match wrapper version %s", dockerfile.getFileName(), wrapperVersion)
                    .isEqualTo(wrapperVersion);
        }
    }

    @Test
    @DisplayName("All Dockerfiles must use the exact same base image tag and digest")
    void repoDockerfilesMustUseIdenticalBaseImageAndDigest() throws IOException {
        final List<MavenImageSpec> specs = DOCKERFILES.stream()
                .map(path -> {
                    try {
                        return parseMavenImageSpecFromDockerfile(path);
                    } catch (IOException e) {
                        throw new UncheckedIOException(e);
                    }
                })
                .toList();

        final MavenImageSpec first = specs.get(0);
        for (final MavenImageSpec spec : specs) {
            assertThat(spec.fullImageRef())
                    .as("Full image reference must be identical across all Dockerfiles")
                    .isEqualTo(first.fullImageRef());
            assertThat(spec.sha256Digest())
                    .as("SHA256 digest must be identical across all Dockerfiles")
                    .isEqualTo(first.sha256Digest());
        }
    }

    @Test
    @DisplayName("All Dockerfile base images must have a valid 64-character hex SHA-256 digest")
    void repoDockerfilesMustPinValidSha256Digest() throws IOException {
        for (final Path dockerfile : DOCKERFILES) {
            final MavenImageSpec spec = parseMavenImageSpecFromDockerfile(dockerfile);
            assertThat(spec.sha256Digest())
                    .as("Digest in %s must be 64 hex characters", dockerfile.getFileName())
                    .matches(SHA256_PATTERN);
        }
    }

    // ---------------------------------------------------------------------------------------------
    // Unit tests: Average, Edge, and Error cases for parsing and validation logic
    // ---------------------------------------------------------------------------------------------

    @Test
    @DisplayName("Unit: Average case - parses standard wrapper properties")
    void unitAverageCaseParsesWrapperProperties() {
        final String url = "https://repo.maven.apache.org/maven2/org/apache/maven/apache-maven/3.9.16/apache-maven-3.9.16-bin.zip";
        final String version = parseMavenVersionFromUrl(url);
        assertThat(version).isEqualTo("3.9.16");
    }

    @Test
    @DisplayName("Unit: Average case - parses standard Dockerfile content")
    void unitAverageCaseParsesDockerfile() {
        final String content = "# syntax=docker/dockerfile:1\n"
                + "FROM maven:3.9.16-eclipse-temurin-21-noble@sha256:99e61abcff91a9b1333463bd8451fb18495d6eba9250ac66a338b518f8278320 AS build\n"
                + "WORKDIR /app\n";
        final MavenImageSpec spec = parseMavenImageSpecFromContent(content, "test/Dockerfile");
        assertThat(spec.mavenVersion()).isEqualTo("3.9.16");
        assertThat(spec.tag()).isEqualTo("3.9.16-eclipse-temurin-21-noble");
        assertThat(spec.sha256Digest()).isEqualTo("99e61abcff91a9b1333463bd8451fb18495d6eba9250ac66a338b518f8278320");
        assertThat(spec.fullImageRef())
                .isEqualTo("maven:3.9.16-eclipse-temurin-21-noble@sha256:99e61abcff91a9b1333463bd8451fb18495d6eba9250ac66a338b518f8278320");
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "FROM  maven:3.9.16-eclipse-temurin-21-noble@sha256:99e61abcff91a9b1333463bd8451fb18495d6eba9250ac66a338b518f8278320  AS  build",
            "\tFROM\tmaven:3.9.16-eclipse-temurin-21-noble@sha256:99e61abcff91a9b1333463bd8451fb18495d6eba9250ac66a338b518f8278320 AS build\r\n",
            "from maven:3.9.16-eclipse-temurin-21-noble@sha256:99e61abcff91a9b1333463bd8451fb18495d6eba9250ac66a338b518f8278320 as build"
    })
    @DisplayName("Unit: Edge case - handles whitespace, tabs, and casing variations in Dockerfile")
    void unitEdgeCaseHandlesWhitespaceAndCasing(final String line) {
        final MavenImageSpec spec = parseMavenImageSpecFromContent(line, "edge/Dockerfile");
        assertThat(spec.mavenVersion()).isEqualTo("3.9.16");
        assertThat(spec.sha256Digest()).isEqualTo("99e61abcff91a9b1333463bd8451fb18495d6eba9250ac66a338b518f8278320");
    }

    @Test
    @DisplayName("Unit: Edge case - multi-stage Dockerfile extracts the Maven build stage correctly")
    void unitEdgeCaseMultiStageDockerfile() {
        final String content = "# Comments before\n"
                + "FROM maven:3.9.16-eclipse-temurin-21-noble@sha256:99e61abcff91a9b1333463bd8451fb18495d6eba9250ac66a338b518f8278320 AS build\n"
                + "RUN mvn package\n"
                + "FROM gcr.io/distroless/java21-debian12:nonroot@sha256:7e37784d94dccbf5ccb195c73b295f5ad00cd266512dfbac12eb9c3c28f8077d\n"
                + "COPY --from=build /app/app.jar /app.jar\n";
        final MavenImageSpec spec = parseMavenImageSpecFromContent(content, "multistage/Dockerfile");
        assertThat(spec.mavenVersion()).isEqualTo("3.9.16");
    }

    @Test
    @DisplayName("Unit: Error case - Dockerfile without pinned SHA256 digest fails fast")
    void unitErrorCaseMissingDigestThrows() {
        final String content = "FROM maven:3.9.16-eclipse-temurin-21-noble AS build\n";
        assertThatThrownBy(() -> parseMavenImageSpecFromContent(content, "nodigest/Dockerfile"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("No pinned Maven base image found");
    }

    @Test
    @DisplayName("Unit: Error case - Dockerfile with malformed SHA256 digest fails fast")
    void unitErrorCaseMalformedDigestThrows() {
        final String content = "FROM maven:3.9.16-eclipse-temurin-21-noble@sha256:short123 AS build\n";
        assertThatThrownBy(() -> parseMavenImageSpecFromContent(content, "baddigest/Dockerfile"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("No pinned Maven base image found");
    }

    @Test
    @DisplayName("Unit: Error case - Wrapper URL with invalid or missing version format throws")
    void unitErrorCaseInvalidWrapperUrlThrows() {
        assertThatThrownBy(() -> parseMavenVersionFromUrl("https://repo.maven.apache.org/invalid-url.zip"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Unable to parse Maven version from wrapper distributionUrl");
    }

    // ---------------------------------------------------------------------------------------------
    // Helper Methods
    // ---------------------------------------------------------------------------------------------

    private static String extractMavenVersionFromWrapper(final Path propertiesPath) throws IOException {
        final Properties properties = new Properties();
        try (InputStream in = Files.newInputStream(propertiesPath)) {
            properties.load(in);
        }
        final String url = properties.getProperty("distributionUrl");
        if (url == null || url.isBlank()) {
            throw new IllegalArgumentException("distributionUrl property not found in " + propertiesPath);
        }
        return parseMavenVersionFromUrl(url);
    }

    private static String parseMavenVersionFromUrl(final String url) {
        final Matcher matcher = WRAPPER_URL_VERSION_PATTERN.matcher(url);
        if (matcher.find()) {
            return matcher.group(1);
        }
        throw new IllegalArgumentException("Unable to parse Maven version from wrapper distributionUrl: " + url);
    }

    private static MavenImageSpec parseMavenImageSpecFromDockerfile(final Path dockerfilePath) throws IOException {
        final String content = Files.readString(dockerfilePath);
        return parseMavenImageSpecFromContent(content, dockerfilePath.toString());
    }

    private static MavenImageSpec parseMavenImageSpecFromContent(final String content, final String fileName) {
        final String[] lines = content.split("\\R");
        for (final String line : lines) {
            final Matcher matcher = DOCKERFILE_FROM_MAVEN_PATTERN.matcher(line);
            if (matcher.matches()) {
                final String fullRef = matcher.group(1);
                final String tag = matcher.group(2);
                final String digest = matcher.group(3);
                final String version = tag.split("-")[0];
                return new MavenImageSpec(fullRef, tag, version, digest);
            }
        }
        throw new IllegalArgumentException("No pinned Maven base image found in " + fileName);
    }
}
