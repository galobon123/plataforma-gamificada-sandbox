package ar.edu.utn.frc.tup.p4.grading.adapter.persistence;

import ar.edu.utn.frc.tup.p4.grading.domain.TargetOption;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentMatchers;
import org.springframework.data.domain.Sort;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Unit tests for {@link TargetOptionsAdapter}: the active and default filters run in the
 * query, not over a full table scan (issue #483, O4-011).
 */
class TargetOptionsAdapterTest {

    private final PipelineTargetJpaRepository repository = mock(PipelineTargetJpaRepository.class);
    private final TargetOptionsAdapter adapter = new TargetOptionsAdapter(repository);

    @Test
    void findActiveOrderedByIdQueriesOnlyActiveRows() {
        when(repository.findByActiveTrueOrderByIdAsc())
                .thenReturn(List.of(entity(1L, "GitHub Actions", true), entity(2L, "Jenkins", false)));

        final List<TargetOption> result = adapter.findActiveOrderedById();

        assertThat(result).extracting(TargetOption::id).containsExactly(1L, 2L);
        verify(repository, never()).findAll(ArgumentMatchers.<Sort>any());
    }

    @Test
    void findDefaultQueriesTheActiveDefaultRow() {
        when(repository.findByDefaultTargetTrueAndActiveTrue())
                .thenReturn(Optional.of(entity(1L, "GitHub Actions", true)));

        assertThat(adapter.findDefault()).map(TargetOption::id).contains(1L);
        verify(repository, never()).findAll(ArgumentMatchers.<Sort>any());
    }

    @Test
    void findDefaultIsEmptyWhenThereIsNoActiveDefault() {
        when(repository.findByDefaultTargetTrueAndActiveTrue()).thenReturn(Optional.empty());

        assertThat(adapter.findDefault()).isEmpty();
    }

    private static PipelineTargetEntity entity(final long id, final String name, final boolean isDefault) {
        final PipelineTargetEntity entity = new PipelineTargetEntity();
        entity.setId(id);
        entity.setName(name);
        entity.setKind("GITHUB_ACTIONS");
        entity.setActive(true);
        entity.setDefaultTarget(isDefault);
        return entity;
    }
}
