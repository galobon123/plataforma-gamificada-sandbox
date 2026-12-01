package ar.edu.utn.frc.tup.p4.grading.adapter.persistence;

import ar.edu.utn.frc.tup.p4.grading.domain.target.PipelineTargetKind;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

class ExecutorKindsTest {

    @Test
    @DisplayName("Parses every known kind")
    void parsesKnownKinds() {
        for (final PipelineTargetKind kind : PipelineTargetKind.values()) {
            assertEquals(kind, ExecutorKinds.parse(kind.name()));
        }
    }

    @Test
    @DisplayName("Null and unknown values map to null")
    void nullAndUnknownMapToNull() {
        assertNull(ExecutorKinds.parse(null));
        assertNull(ExecutorKinds.parse("TRAVIS"));
    }
}
