package ar.edu.utn.frc.tup.p4.grading;

import ar.edu.utn.frc.tup.p4.grading.domain.config.GradingConfigParser;
import ar.edu.utn.frc.tup.p4.grading.domain.config.GradingProfileLimitPolicy;
import ar.edu.utn.frc.tup.p4.grading.domain.config.GradingYamlParser;
import ar.edu.utn.frc.tup.p4.grading.domain.port.GradingProfileCatalog;
import ar.edu.utn.frc.tup.p4.grading.domain.profile.CardSelector;
import ar.edu.utn.frc.tup.p4.grading.domain.profile.CardType;
import ar.edu.utn.frc.tup.p4.grading.domain.profile.GradingProfile;
import ar.edu.utn.frc.tup.p4.grading.domain.profile.GradingProfileTestFixtures;

import java.math.BigDecimal;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Shared test fixtures for grading profile catalog, limit policies, and parsers.
 */
public final class GradingProfileFixtures {

    /** Test runner image reference pinned by sha256. */
    public static final String TEST_IMAGE = "ghcr.io/test/runner@sha256:" + "a".repeat(64);

    /** Standard java21-junit profile configured for tests. */
    public static final GradingProfile JAVA21_DEFAULT = GradingProfileFixtures.withoutMinimums(
            "java21-junit",
            "Java 21 + JUnit 5",
            true,
            TEST_IMAGE,
            null,
            null,
            new BigDecimal("2.00"),
            512,
            120,
            1024,
            120,
            1024,
            List.of(10, 20, 30, 60, 120),
            List.of(256, 512, 1024),
            GradingProfileTestFixtures.SEED.cardTypes(), null
    );

    /** Profile of the Vitest runner: its selectors name test files and describe > it paths. */
    public static final GradingProfile NODE22_VITEST = GradingProfileFixtures.withoutMinimums(
            "node22-vitest",
            "Node 22 + Vitest",
            true,
            "ghcr.io/test/node22-vitest@sha256:" + "b".repeat(64),
            null,
            null,
            new BigDecimal("2.00"),
            128,
            60,
            512,
            60,
            512,
            List.of(10, 30, 60),
            List.of(256, 512),
            List.of(
                    new CardType("methods", "Tests of a file", List.of(
                            new CardSelector("classes", "File", CardSelector.VITEST_TEST_FILE, 1, 1),
                            new CardSelector("methods", "Tests", CardSelector.VITEST_TEST_NAME, 1, 100))),
                    new CardType("class", "Whole file", List.of(
                            new CardSelector("classes", "File", CardSelector.VITEST_TEST_FILE, 1, 1)))),
            null
    );

    /** Profile of the Spring Boot runner: its selectors name a single fully-qualified class. */
    public static final GradingProfile JAVA_SPRING = GradingProfileFixtures.withoutMinimums(
            "java21-spring",
            "Java 21 + Spring Boot",
            true,
            "ghcr.io/test/java21-spring@sha256:" + "c".repeat(64),
            null,
            null,
            new BigDecimal("2.00"),
            512,
            60,
            1024,
            60,
            1024,
            List.of(10, 20, 30, 60),
            List.of(512, 1024),
            List.of(new CardType("class", "Whole class", List.of(
                    new CardSelector("classes", "Class", CardSelector.JAVA_BINARY_NAME, 1, 1)))),
            null
    );

    /** A Spring-like profile that asks for at least 40 s and 320 MB, as in V60 (at most 60 s and 1024 MB). */
    public static final GradingProfile JAVA_SPRING_WITH_MINIMUMS = new GradingProfile(
            "java21-spring",
            "Java 21 + Spring Boot",
            true,
            "ghcr.io/test/java21-spring@sha256:" + "c".repeat(64),
            null,
            null,
            new BigDecimal("2.00"),
            512,
            40,
            320,
            60,
            1024,
            60,
            1024,
            List.of(60),
            List.of(512, 1024),
            List.of(new CardType("class", "Whole class", List.of(
                    new CardSelector("classes", "Class", CardSelector.JAVA_BINARY_NAME, 1, 1)))),
            null
    );

    private GradingProfileFixtures() {
    }

    /**
     * Builds a profile with no minimum of its own: its minimums are the global floors
     * ({@link GradingProfile#MIN_TIMEOUT_SEC}, {@link GradingProfile#MIN_MEMORY_MB}).
     *
     * @param id profile identifier
     * @param displayName friendly name
     * @param active whether profile is available
     * @param image runner image pinned by sha256
     * @param desktopToolchainImage optional desktop toolchain image
     * @param desktopAlignmentNote optional alignment note between images
     * @param cpus CPU allocation
     * @param pids process limit
     * @param defaultTimeoutSec default timeout in seconds
     * @param defaultMemoryMb default memory in MB
     * @param maxTimeoutSec maximum timeout in seconds
     * @param maxMemoryMb maximum memory in MB
     * @param timeoutOptionsSec available timeout choices in seconds
     * @param memoryOptionsMb available memory choices in MB
     * @param cardTypes supported card types
     * @param toolVersion optional tool version shipped by the image
     * @return the profile
     */
    public static GradingProfile withoutMinimums(final String id, final String displayName, final boolean active,
                                                 final String image, final String desktopToolchainImage,
                                                 final String desktopAlignmentNote, final BigDecimal cpus,
                                                 final int pids, final int defaultTimeoutSec,
                                                 final int defaultMemoryMb, final int maxTimeoutSec,
                                                 final int maxMemoryMb, final List<Integer> timeoutOptionsSec,
                                                 final List<Integer> memoryOptionsMb, final List<CardType> cardTypes,
                                                 final String toolVersion) {
        return new GradingProfile(id, displayName, active, image, desktopToolchainImage, desktopAlignmentNote, cpus,
                pids, GradingProfile.MIN_TIMEOUT_SEC, GradingProfile.MIN_MEMORY_MB, defaultTimeoutSec,
                defaultMemoryMb, maxTimeoutSec, maxMemoryMb, timeoutOptionsSec, memoryOptionsMb, cardTypes,
                toolVersion);
    }

    /**
     * Creates an in-memory catalog with the default {@code java21-junit} profile.
     *
     * @return in-memory catalog
     */
    public static InMemoryGradingProfileCatalog catalog() {
        return new InMemoryGradingProfileCatalog(JAVA21_DEFAULT);
    }

    /**
     * Creates an in-memory catalog initialized with the specified profiles.
     *
     * @param profiles initial profiles
     * @return in-memory catalog
     */
    public static InMemoryGradingProfileCatalog catalog(final GradingProfile... profiles) {
        return new InMemoryGradingProfileCatalog(profiles);
    }

    /**
     * Creates a {@link GradingProfileLimitPolicy} backed by the default in-memory catalog.
     *
     * @return profile limit policy
     */
    public static GradingProfileLimitPolicy policy() {
        return new GradingProfileLimitPolicy(catalog());
    }

    /**
     * Creates a {@link GradingProfileLimitPolicy} backed by the given catalog.
     *
     * @param catalog catalog port
     * @return profile limit policy
     */
    public static GradingProfileLimitPolicy policy(final GradingProfileCatalog catalog) {
        return new GradingProfileLimitPolicy(catalog);
    }

    /**
     * Creates a {@link GradingConfigParser} backed by default test profile limits.
     *
     * @return grading config parser
     */
    public static GradingConfigParser parser() {
        return new GradingYamlParser(policy());
    }

    /**
     * Creates a {@link GradingConfigParser} backed by the given policy.
     *
     * @param policy custom profile limit policy
     * @return grading config parser
     */
    public static GradingConfigParser parser(final GradingProfileLimitPolicy policy) {
        return new GradingYamlParser(policy);
    }

    /**
     * Creates a {@link GradingConfigParser} backed by the given catalog.
     *
     * @param catalog custom catalog
     * @return grading config parser
     */
    public static GradingConfigParser parser(final GradingProfileCatalog catalog) {
        return new GradingYamlParser(policy(catalog));
    }

    /**
     * In-memory implementation of {@link GradingProfileCatalog} for tests.
     */
    public static final class InMemoryGradingProfileCatalog implements GradingProfileCatalog {

        private final Map<String, GradingProfile> profiles = new ConcurrentHashMap<>();

        /**
         * Creates catalog with initial profiles.
         *
         * @param initial profiles to initialize
         */
        public InMemoryGradingProfileCatalog(final GradingProfile... initial) {
            for (final GradingProfile profile : initial) {
                profiles.put(profile.id(), profile);
            }
        }

        /**
         * Registers or updates a profile in the catalog.
         *
         * @param profile profile to register
         */
        public void register(final GradingProfile profile) {
            profiles.put(profile.id(), profile);
        }

        /**
         * Removes a profile by identifier.
         *
         * @param id profile identifier
         */
        public void remove(final String id) {
            profiles.remove(id);
        }

        @Override
        public Optional<GradingProfile> find(final String id) {
            return Optional.ofNullable(profiles.get(id));
        }

        @Override
        public List<GradingProfile> findAll() {
            return profiles.values().stream()
                    .sorted(Comparator.comparing(GradingProfile::id))
                    .toList();
        }

        @Override
        public List<GradingProfile> findActive() {
            return profiles.values().stream()
                    .filter(GradingProfile::active)
                    .sorted(Comparator.comparing(GradingProfile::id))
                    .toList();
        }
    }
}
