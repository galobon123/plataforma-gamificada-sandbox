package ar.edu.utn.frc.tup.p4.messaging.events;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;

/** Protects the timestamp policy shared by the event contracts. */
class UtcTimestampsTest {

    @ParameterizedTest
    @ValueSource(strings = {
            "2026-10-18T18:00:00Z",
            "2026-10-18T18:00:00.123456789Z",
            "2026-10-18T18:00:00z"
    })
    void acceptsUtcInstantsIncludingTheExistingLowercaseSuffix(String candidate) {
        assertThat(UtcTimestamps.isValidUtcInstant(candidate)).isTrue();
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {
            " ", "arbitrary text", "2026-10-18", "2026-13-18T18:00:00Z",
            "2026-10-18T18:00:00+00:00", "2026-10-18T20:00:00+02:00",
            "2026-10-18T15:00:00-03:00", "2026-10-18T18:00:00",
            " 2026-10-18T18:00:00Z", "2026-10-18T18:00:00Z "
    })
    void rejectsMissingMalformedAndOffsetTimestamps(String candidate) {
        assertThat(UtcTimestamps.isValidUtcInstant(candidate)).isFalse();
    }
}
