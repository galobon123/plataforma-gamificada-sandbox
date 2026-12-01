package ar.edu.utn.frc.tup.p4.executions.adapter.persistence;

import ar.edu.utn.frc.tup.p4.TestOrganizationIds;

import ar.edu.utn.frc.tup.p4.executions.domain.Execution;
import ar.edu.utn.frc.tup.p4.executions.domain.ExecutionDetail;
import ar.edu.utn.frc.tup.p4.executions.domain.ExecutionStatus;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ExecutionReaderAdapterTest {

    private static final UUID ORGANIZATION_ID = UUID.fromString("22222222-2222-4222-8222-222222222222");

    @Mock
    private SpringDataExecutionRepository repository;

    @InjectMocks
    private ExecutionReaderAdapter readerAdapter;

    @Test
    void mapsEntityToExecutionDetailWhenFound() {
        final UUID id = UUID.randomUUID();
        final Execution execution = Execution.createForSource(
                "key-1",
                "java21-junit",
                "s1",
                "c1",
                TestOrganizationIds.ORGANIZATION_ID,
                "fingerprint"
        );
        final ExecutionEntity entity = ExecutionEntity.fromDomain(execution);
        entity.setStatus(ExecutionStatus.COMPLETED.name());
        entity.setStdout("salida");
        entity.setStderr("error");
        entity.setReports("[]");
        entity.setToolExitCode(0);

        when(repository.findByIdAndOrganizationId(id, ORGANIZATION_ID)).thenReturn(Optional.of(entity));

        final Optional<ExecutionDetail> detail = readerAdapter.findById(id, ORGANIZATION_ID);

        assertThat(detail).isPresent();
        assertThat(detail.get().id()).isEqualTo(entity.getId());
        assertThat(detail.get().status()).isEqualTo(ExecutionStatus.COMPLETED);
        assertThat(detail.get().stdout()).isEqualTo("salida");
        assertThat(detail.get().stderr()).isEqualTo("error");
        assertThat(detail.get().reports()).isEqualTo("[]");
        assertThat(detail.get().toolExitCode()).isZero();
    }

    @Test
    void returnsEmptyWhenNotFound() {
        final UUID id = UUID.randomUUID();
        when(repository.findByIdAndOrganizationId(id, ORGANIZATION_ID)).thenReturn(Optional.empty());

        final Optional<ExecutionDetail> detail = readerAdapter.findById(id, ORGANIZATION_ID);

        assertThat(detail).isEmpty();
    }
}
