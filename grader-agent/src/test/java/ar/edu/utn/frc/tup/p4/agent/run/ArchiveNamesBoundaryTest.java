package ar.edu.utn.frc.tup.p4.agent.run;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** Normalization of {@link ArchiveNames#segments}; the rejections are covered by {@code SourceArchiveTest}. */
class ArchiveNamesBoundaryTest {

    @Test
    void theRootAndCurrentDirectoryHaveNoSegments() throws RunException {
        assertThat(ArchiveNames.segments("")).isEmpty();
        assertThat(ArchiveNames.segments(".")).isEmpty();
        assertThat(ArchiveNames.segments("./././")).isEmpty();
    }

    @Test
    void dotsAndTheTrailingSlashAreDropped() throws RunException {
        assertThat(ArchiveNames.segments("./src/./main/./App.java")).containsExactly("src", "main", "App.java");
        assertThat(ArchiveNames.segments("src/main/")).containsExactly("src", "main");
    }
}
