package ar.edu.utn.frc.tup.p4.grading.adapter.persistence;

import ar.edu.utn.frc.tup.p4.grading.domain.profile.ToolSnapshot;
import ar.edu.utn.frc.tup.p4.grading.domain.profile.ToolSnapshotUnreadableException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.math.BigDecimal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * HU-12.3-T2 (code review): every key of {@code tool_snapshot} except the nullable {@code tool_version} is
 * required, so a damaged snapshot fails loudly instead of defaulting a limit to zero.
 */
class ToolSnapshotJsonTest {

    private static final String IMAGE = "ghcr.io/test/runner@sha256:" + "a".repeat(64);

    private static String json(final String omittedKey) {
        final String[] entries = {
            "\"image\":\"" + IMAGE + "\"",
            "\"tool_version\":\"1.2.2\"",
            "\"cpus\":2.00",
            "\"pids\":512",
            "\"timeout_sec\":120",
            "\"memory_mb\":1024",
            "\"max_timeout_sec\":600",
            "\"max_memory_mb\":2048"
        };
        final StringBuilder out = new StringBuilder("{");
        for (final String entry : entries) {
            if (omittedKey == null || !entry.startsWith("\"" + omittedKey + "\"")) {
                out.append(out.length() > 1 ? "," : "").append(entry);
            }
        }
        return out.append('}').toString();
    }

    @Test
    void aCompleteSnapshotIsRead() {
        assertThat(GradingJobEntity.ToolSnapshotJson.parse(json(null))).isEqualTo(
                new ToolSnapshot(IMAGE, "1.2.2", new BigDecimal("2.00"), 512, 120, 1024, 600, 2048));
    }

    @Test
    void aMissingToolVersionIsAnUnversionedSnapshot() {
        assertThat(GradingJobEntity.ToolSnapshotJson.parse(json("tool_version")).toolVersion()).isNull();
    }

    @ParameterizedTest
    @ValueSource(strings = {"image", "cpus", "pids", "timeout_sec", "memory_mb", "max_timeout_sec",
        "max_memory_mb"})
    void aMissingKeyFailsInsteadOfDefaulting(final String key) {
        assertThatThrownBy(() -> GradingJobEntity.ToolSnapshotJson.parse(json(key)))
                .isInstanceOf(ToolSnapshotUnreadableException.class)
                .hasMessageContaining(key);
    }

    @Test
    void aNullImageFails() {
        assertThatThrownBy(() -> GradingJobEntity.ToolSnapshotJson.parse(json(null).replace(
                "\"" + IMAGE + "\"", "null")))
                .isInstanceOf(ToolSnapshotUnreadableException.class)
                .hasMessageContaining("image");
    }

    @Test
    void malformedJsonFails() {
        assertThatThrownBy(() -> GradingJobEntity.ToolSnapshotJson.parse("{not json"))
                .isInstanceOf(ToolSnapshotUnreadableException.class)
                .hasMessageContaining("unreadable");
    }
}
