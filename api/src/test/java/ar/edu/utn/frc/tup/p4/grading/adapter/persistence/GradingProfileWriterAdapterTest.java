package ar.edu.utn.frc.tup.p4.grading.adapter.persistence;

import ar.edu.utn.frc.tup.p4.grading.GradingProfileFixtures;
import ar.edu.utn.frc.tup.p4.grading.domain.port.GradingProfileCatalog;
import ar.edu.utn.frc.tup.p4.grading.domain.port.GradingProfileWriter;
import ar.edu.utn.frc.tup.p4.grading.domain.profile.CardSelector;
import ar.edu.utn.frc.tup.p4.grading.domain.profile.CardType;
import ar.edu.utn.frc.tup.p4.grading.domain.profile.GradingProfile;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

import static ar.edu.utn.frc.tup.p4.testbuilder.GradingJobEntityTestBuilder.aGradingJobEntity;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * Writer side of the profile catalog adapter, and the in-flight job counter the admin guard relies on, against H2.
 */
@SpringBootTest
@ActiveProfiles("test")
class GradingProfileWriterAdapterTest {

    private static final String ID = "writer-test";

    private static final String IMAGE = "ghcr.io/test/runner@sha256:"
            + "cccccccccccccccccccccccccccccccccccccccccccccccccccccccccccccccc";

    @Autowired
    private GradingProfileWriter writer;

    @Autowired
    private GradingProfileCatalog catalog;

    @Autowired
    private GradingJobRepository jobRepository;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @AfterEach
    void cleanUp() {
        jdbcTemplate.update("DELETE FROM grading_job WHERE profile_id = ?", ID);
        jdbcTemplate.update("DELETE FROM grading_profile WHERE id = ?", ID);
    }

    @Test
    void saveInsertsANewProfileThatTheCatalogReadsBack() {
        final GradingProfile saved = writer.save(profile("Writer test", 60, 512));

        assertThat(saved.id()).isEqualTo(ID);
        final GradingProfile found = catalog.find(ID).orElseThrow();
        assertThat(found.displayName()).isEqualTo("Writer test");
        assertThat(found.active()).isFalse();
        assertThat(found.cpus()).isEqualByComparingTo(new BigDecimal("1.50"));
        assertThat(found.timeoutOptionsSec()).containsExactly(30, 60);
        assertThat(found.cardTypes()).hasSize(1);
        assertThat(found.cardTypes().get(0).selectors().get(0).format()).isEqualTo("java-binary-name");
    }

    @Test
    void saveUpdatesAnExistingProfileAndKeepsItsCreationTime() {
        writer.save(profile("Writer test", 60, 512));
        final Instant createdBefore = jdbcTemplate.queryForObject(
                "SELECT created_at FROM grading_profile WHERE id = ?", java.sql.Timestamp.class, ID).toInstant();

        writer.save(profile("Renamed", 120, 1024));

        final GradingProfile found = catalog.find(ID).orElseThrow();
        assertThat(found.displayName()).isEqualTo("Renamed");
        assertThat(found.maxTimeoutSec()).isEqualTo(120);
        final Instant createdAfter = jdbcTemplate.queryForObject(
                "SELECT created_at FROM grading_profile WHERE id = ?", java.sql.Timestamp.class, ID).toInstant();
        assertThat(createdAfter).isEqualTo(createdBefore);
        assertThat(catalog.findAll().stream().filter(p -> ID.equals(p.id()))).hasSize(1);
    }

    @Test
    void saveKeepsTheDesktopAlignmentNote() {
        writer.save(withNote("a note"));

        assertThat(catalog.find(ID).orElseThrow().desktopAlignmentNote()).isEqualTo("a note");
    }

    @Test
    void countByProfileIdAndStateInCountsOnlyTheGivenStatesOfThatProfile() {
        writer.save(profile("Writer test", 60, 512));
        jobRepository.save(aGradingJobEntity().withJobId(null).withProfileId(ID).withState("PENDING").build());
        jobRepository.save(aGradingJobEntity().withJobId(null).withProfileId(ID).withState("RUNNING").build());
        jobRepository.save(aGradingJobEntity().withJobId(null).withProfileId(ID).withState("DISPATCHED").build());
        jobRepository.save(aGradingJobEntity().withJobId(null).withProfileId(ID).withState("COMPLETED").build());

        assertThat(jobRepository.countByProfileIdAndStateIn(ID, List.of("DISPATCHED", "RUNNING"))).isEqualTo(2L);
        assertThat(jobRepository.countByProfileIdAndStateIn("other-profile", List.of("RUNNING"))).isZero();
    }

    private static GradingProfile profile(final String name, final int maxTimeout, final int maxMemory) {
        return GradingProfileFixtures.withoutMinimums(ID, name, false, IMAGE, null, null, new BigDecimal("1.50"), 128,
                30, 256, maxTimeout, maxMemory, List.of(30, 60), List.of(256, 512),
                List.of(new CardType("class", "Class", List.of(
                        new CardSelector("classes", "Class", "java-binary-name", 1, 1)))), null);
    }

    private static GradingProfile withNote(final String note) {
        return GradingProfileFixtures.withoutMinimums(ID, "Writer test", false, IMAGE, null, note, new BigDecimal("1.50"), 128,
                30, 256, 60, 512, List.of(30, 60), List.of(256, 512),
                List.of(new CardType("class", "Class", List.of(
                        new CardSelector("classes", "Class", "java-binary-name", 1, 1)))), null);
    }
}
