package ar.edu.utn.frc.tup.p4.sqlops;

import ar.edu.utn.frc.tup.p4.sqlops.adapter.SqlOperationProperties;
import ar.edu.utn.frc.tup.p4.sqlops.domain.SqlOperationException;
import ar.edu.utn.frc.tup.p4.sqlops.domain.SqlOperationStore;
import ar.edu.utn.frc.tup.p4.sqlops.domain.SqlWorkRecord;
import ar.edu.utn.frc.tup.p4.sqlops.usecase.SqlOperationService;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class SqlOperationServiceTest {
    private static final String IMAGE = "fixture/sql@sha256:" + "a".repeat(64);

    @Test
    void disabledOrOfflineExecutionCannotAdmitNewWorkButHistoricalEvidenceRemainsReadable() {
        var store = mock(SqlOperationStore.class);
        var input = SqlOperationFixtures.input(UUID.randomUUID());
        when(store.find(any())).thenReturn(Optional.empty());
        var disabled = new SqlOperationService(store, 2, IMAGE, false);
        assertThat(disabled.available()).isFalse();
        assertThatThrownBy(() -> disabled.create("practical", input)).isInstanceOf(SqlOperationException.class);
        var offline = new SqlOperationService(store, 2, IMAGE, true);
        assertThatThrownBy(() -> offline.create("practical", input)).isInstanceOf(SqlOperationException.class);
        verify(store, never()).admit(anyString(), any(), anyString(), anyInt());
        var completed = new SqlWorkRecord(input.operationId(), "practical", input, IMAGE,
                SqlWorkRecord.State.COMPLETED, null, 1, null, Instant.now(), Instant.now());
        when(store.find(input.operationId())).thenReturn(Optional.of(completed));
        when(store.admit("practical", input, IMAGE, 2)).thenReturn(completed);
        assertThat(disabled.get("practical", input.operationId())).isEqualTo(completed);
        assertThat(disabled.create("practical", input)).isEqualTo(completed);
    }

    @Test
    void aServiceCannotReadRetryOrCancelAnotherServicesOperation() {
        var store = mock(SqlOperationStore.class);
        var input = SqlOperationFixtures.input(UUID.randomUUID());
        when(store.find(input.operationId())).thenReturn(Optional.of(new SqlWorkRecord(input.operationId(), "owner", input,
                IMAGE, SqlWorkRecord.State.QUEUED, null, 0, null, Instant.now(), Instant.now())));
        var service = new SqlOperationService(store, 2, IMAGE, true);
        assertThatThrownBy(() -> service.get("foreign", input.operationId())).isInstanceOf(SqlOperationException.class);
        assertThatThrownBy(() -> service.cancel("foreign", input.operationId())).isInstanceOf(SqlOperationException.class);
        assertThatThrownBy(() -> service.retry("foreign", input.operationId())).isInstanceOf(SqlOperationException.class);
        verify(store, never()).cancel(any());
        verify(store, never()).retry(any(), anyInt());
    }

    @Test
    void oversizedMaterialAndInvalidVisibleContextsAreRejectedBeforeTouchingTheQueue() {
        var store = mock(SqlOperationStore.class);
        var service = new SqlOperationService(store, 2, IMAGE, true);
        var small = SqlOperationFixtures.input(UUID.randomUUID());
        var oversized = new ar.edu.utn.frc.tup.p4.sqlcontract.SqlOperationInput(1, small.operationId(), small.operation(),
                small.exerciseSnapshot(), small.responseSnapshot(), small.contextId(), small.engineVersion(),
                ar.edu.utn.frc.tup.p4.sqlcontract.SqlJson.MAPPER.valueToTree(java.util.Map.of("kind", "QUERY",
                        "schema", "x".repeat(ar.edu.utn.frc.tup.p4.sqlcontract.SqlJson.MAX_INPUT_BYTES))),
                null, small.limits());
        assertThatThrownBy(() -> service.create("practical", oversized)).isInstanceOf(SqlOperationException.class)
                .extracting(failure -> ((SqlOperationException) failure).code()).isEqualTo(SqlOperationException.Code.BAD_INPUT);
        for (String context : java.util.Arrays.asList(null, " ", "c".repeat(201))) {
            assertThatThrownBy(() -> service.cancelVisible("practical", context)).isInstanceOf(SqlOperationException.class);
        }
        verifyNoInteractions(store);
    }

    @Test
    void activationRequiresAnImmutableImageAndExplicitNonemptyServiceIdentities() {
        assertThatThrownBy(() -> new SqlOperationProperties(true, true, "sql:latest", List.of("practical"), 2, 32, 2))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new SqlOperationProperties(true, true, IMAGE, List.of(), 2, 32, 2))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new SqlOperationProperties(true, true, IMAGE, List.of(""), 2, 32, 2))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(new SqlOperationProperties(false, false, "", null, 2, 32, 2).enabled()).isFalse();
    }
}
