package ar.edu.utn.frc.tup.p4.executions.adapter.controller;

import ar.edu.utn.frc.tup.p4.shared.errors.CorruptReportsColumnException;
import ar.edu.utn.frc.tup.p4.executions.domain.ExecutionDetail;
import ar.edu.utn.frc.tup.p4.executions.domain.ExecutionStatus;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.assertj.core.util.Throwables.getStackTrace;

class RawResultResponseTest {

    private static final UUID EXEC_ID = UUID.fromString("11111111-1111-4111-8111-111111111111");

    @Test
    void returnsNoReportsWhenTheColumnIsNull() {
        assertThat(RawResultResponse.from(detailWithReports(null)).reports()).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "   ", "[]"})
    void returnsNoReportsWhenTheColumnIsBlankOrAnEmptyArray(final String column) {
        assertThat(RawResultResponse.from(detailWithReports(column)).reports()).isEmpty();
    }

    @Test
    void returnsEachReportWithItsBase64ContentUntouched() {
        final String column = "[{\"name\":\"TEST-a.xml\",\"content\":\"PHRlc3RzdWl0ZS8+\"},"
                + "{\"name\":\"sub/b.bin\",\"content\":\"AP8=\"}]";

        final List<RawReportResponse> reports = RawResultResponse.from(detailWithReports(column)).reports();

        assertThat(reports).containsExactly(
                new RawReportResponse("TEST-a.xml", "PHRlc3RzdWl0ZS8+"),
                new RawReportResponse("sub/b.bin", "AP8="));
    }

    @Test
    void readsExactlyWhatTheWorkerWrites() throws Exception {
        // Same text that Base64JsonReportsSerializerTest (worker module) expects for these two files.
        byte[] bytes;
        try (InputStream in = getClass().getResourceAsStream("/reports-column.json")) {
            Objects.requireNonNull(in, "reports-column.json is missing");
            bytes = in.readAllBytes();
        }
        final String column = new String(bytes, StandardCharsets.UTF_8);

        assertThat(RawResultResponse.from(detailWithReports(column)).reports()).containsExactly(
                new RawReportResponse("TEST-a.xml", "PHRlc3RzdWl0ZS8+"),
                new RawReportResponse("sub/b.txt", "aG9sYQ=="));
    }

    @Test
    void keepsTheOtherRawFieldsNextToTheReports() {
        final ExecutionDetail detail = new ExecutionDetail(EXEC_ID, ExecutionStatus.COMPLETED,
                "salida", "error", "[{\"name\":\"r.xml\",\"content\":\"eA==\"}]", 1);

        final RawResultResponse result = RawResultResponse.from(detail);

        assertThat(result.stdout()).isEqualTo("salida");
        assertThat(result.stderr()).isEqualTo("error");
        assertThat(result.exitCode()).isEqualTo(1);
        assertThat(result.reports()).hasSize(1);
    }

    @Test
    void returnsANullExitCodeWhenTheToolNeverRan() {
        final ExecutionDetail detail = new ExecutionDetail(EXEC_ID, ExecutionStatus.COMPLETED,
                null, null, null, null);

        assertThat(RawResultResponse.from(detail).exitCode()).isNull();
    }

    /** T-08-09 (HU-08 CA1): el código de la herramienta pasa tal cual, sin mapearlo a éxito o fallo. */
    @ParameterizedTest
    @ValueSource(ints = {0, 1, 4, 50, 137, 254})
    void returnsTheToolExitCodeExactlyAsStored(final int exitCode) {
        final ExecutionDetail detail = new ExecutionDetail(EXEC_ID, ExecutionStatus.COMPLETED,
                null, null, null, exitCode);

        assertThat(RawResultResponse.from(detail).exitCode()).isEqualTo(exitCode);
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "not json",
        "{\"name\":\"r.xml\",\"content\":\"eA==\"}",
        "[{\"name\":\"r.xml\",\"content\":\"eA==\",\"extra\":1}]",
        "[{\"name\":\"a.xml\",\"name\":\"b.xml\",\"content\":\"eA==\"}]"
    })
    void rejectsAColumnThatIsNotTheExpectedArrayOfReports(final String column) {
        final ExecutionDetail detail = detailWithReports(column);
        assertThatThrownBy(() -> RawResultResponse.from(detail))
                .isInstanceOf(CorruptReportsColumnException.class)
                .hasFieldOrPropertyWithValue("executionId", detail.id())
                .hasFieldOrPropertyWithValue("columnLength", column.length())
                .hasMessage("The reports column is corrupt");
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "null",
        "[null]",
        "[{\"name\":\"r.xml\"}]",
        "[{\"content\":\"eA==\"}]"
    })
    void rejectsAReportThatLacksItsNameOrItsContent(final String column) {
        final ExecutionDetail detail = detailWithReports(column);
        assertThatThrownBy(() -> RawResultResponse.from(detail))
                .isInstanceOf(CorruptReportsColumnException.class)
                .hasFieldOrPropertyWithValue("executionId", detail.id())
                .hasFieldOrPropertyWithValue("columnLength", column.length())
                .hasMessage("The reports column is corrupt");
    }

    @Test
    void neverRepeatsTheContentOfACorruptColumnInTheMessage() {
        Throwable thrown = catchThrowable(() ->
                RawResultResponse.from(detailWithReports("secreto-que-no-es-json")));

        assertThat(thrown).isInstanceOf(CorruptReportsColumnException.class);
        assertThat(thrown.getCause()).isNull();
        assertThat(getStackTrace(thrown))
                .doesNotContain("secreto");
    }

    @Test
    void neverRepeatsTheContentOfAnIncompleteReportEither() {
        Throwable thrown = catchThrowable(() ->
                RawResultResponse.from(detailWithReports("[{\"name\":\"secreto\",\"content\":null}]")));

        assertThat(thrown).isInstanceOf(CorruptReportsColumnException.class);
        assertThat(thrown.getCause()).isNull();
        assertThat(getStackTrace(thrown)).doesNotContain("secreto");
    }

    private ExecutionDetail detailWithReports(final String column) {
        return new ExecutionDetail(EXEC_ID, ExecutionStatus.COMPLETED,
                null, null, column, null);
    }
}
