package ar.edu.utn.frc.tup.p4.grading.domain.profile;

import java.math.BigDecimal;
import java.util.List;

/**
 * Shared test fixtures for grading profile catalog tests and seed verification.
 */
public final class GradingProfileTestFixtures {

    /** Expected alignment note for java21-junit seed profile. */
    public static final String SEED_DESKTOP_ALIGNMENT_NOTE =
            "The grading image and the desktop toolchain differ; "
                    + "see decision 2 in doc-sandbox/arquitectura/02-arquitectura.md.";

    /**
     * Canonical seed grading profile matching V21 PostgreSQL migration and H2 data.sql.
     */
    public static final GradingProfile SEED = new GradingProfile(
            "java21-junit",
            "Java 21 + JUnit 5",
            true,
            "ghcr.io/lautarogperez/ms-sandbox-java21-runner@sha256:"
                    + "5accafed554b9e1dc3a8e88c3fdc935a2d3c3dbad90fdefdf494950571cccc65",
            null,
            SEED_DESKTOP_ALIGNMENT_NOTE,
            new BigDecimal("2.00"),
            512,
            5,
            256,
            120,
            1024,
            120,
            1024,
            List.of(10, 20, 30, 60, 120),
            List.of(256, 512, 1024),
            List.of(
                    new CardType("methods", "Métodos específicos de una clase", List.of(
                            new CardSelector("classes", "Clase", "java-binary-name", 1, 1),
                            new CardSelector("methods", "Métodos", "java-identifier", 1, 100)
                    )),
                    new CardType("class", "Clase completa", List.of(
                            new CardSelector("classes", "Clase", "java-binary-name", 1, 1)
                    ))
            ),
            "1.2.3"
    );

    private GradingProfileTestFixtures() {
    }
}
