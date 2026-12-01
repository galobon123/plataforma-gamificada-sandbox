package ar.edu.utn.frc.tup.p4.grading.adapter.persistence;

import ar.edu.utn.frc.tup.p4.grading.domain.target.PipelineTarget;
import ar.edu.utn.frc.tup.p4.grading.domain.target.PipelineTargetKind;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Unit tests for {@link PipelineTargetsAdapter} and {@link PipelineTarget} (HU-10.1-T2).
 */
class PipelineTargetsAdapterTest {

    private static final Instant FIXED_INSTANT = Instant.parse("2026-10-17T00:00:00Z");

    @Test
    void pipelineTargetNormalizesNullOrBlankRefToMain() {
        final PipelineTarget target = new PipelineTarget(
                1L,
                "GitHub Actions (default)",
                PipelineTargetKind.GITHUB_ACTIONS,
                "usuario-demo/tpi-grading-pipeline",
                "grade.yml",
                "   ",
                null,
                "env:GITHUB_ACTIONS_TOKEN",
                null,
                null,
                true,
                true,
                FIXED_INSTANT,
                FIXED_INSTANT,
                "admin-1"
        );

        assertThat(target.ref()).isEqualTo("main");
    }

    @Test
    void findAllAndSaveDelegateToJpaRepository() {
        final PipelineTargetJpaRepository jpaRepository = mock(PipelineTargetJpaRepository.class);
        final PipelineTargetsAdapter adapter = new PipelineTargetsAdapter(jpaRepository, Clock.fixed(FIXED_INSTANT, ZoneOffset.UTC));

        final PipelineTargetEntity entity = new PipelineTargetEntity(
                1L,
                "GitHub Actions (default)",
                "GITHUB_ACTIONS",
                "usuario-demo/tpi-grading-pipeline",
                "grade.yml",
                "main",
                null,
                "env:GITHUB_ACTIONS_TOKEN",
                "123456",
                "654321",
                true,
                true,
                FIXED_INSTANT,
                FIXED_INSTANT,
                "admin-1"
        );
        when(jpaRepository.findAllByOrderByIdAsc()).thenReturn(List.of(entity));
        when(jpaRepository.findById(1L)).thenReturn(Optional.of(entity));
        when(jpaRepository.findByNameIgnoreCase("github actions (default)")).thenReturn(Optional.of(entity));
        when(jpaRepository.findByDefaultTargetTrue()).thenReturn(Optional.of(entity));
        when(jpaRepository.saveAndFlush(any(PipelineTargetEntity.class))).thenReturn(entity);

        final List<PipelineTarget> all = adapter.findAll();
        assertThat(all).hasSize(1);
        final PipelineTarget first = all.getFirst();
        assertThat(first.id()).isEqualTo(1L);
        assertThat(first.kind()).isEqualTo(PipelineTargetKind.GITHUB_ACTIONS);
        assertThat(first.oidcRepositoryId()).isEqualTo("123456");
        assertThat(first.oidcRepositoryOwnerId()).isEqualTo("654321");

        assertThat(adapter.findById(1L)).contains(first);
        assertThat(adapter.findByNameIgnoreCase("github actions (default)")).contains(first);
        assertThat(adapter.findDefault()).contains(first);

        final PipelineTarget saved = adapter.save(first);
        assertThat(saved).isEqualTo(first);

        adapter.clearDefaultTarget();
        verify(jpaRepository).clearDefaultTarget();

        adapter.deleteById(1L);
        verify(jpaRepository).deleteById(1L);
        verify(jpaRepository).flush();
    }

    @Test
    void saveStampsMissingTimestampsWithTheInjectedClock() {
        final PipelineTargetJpaRepository jpaRepository = mock(PipelineTargetJpaRepository.class);
        final PipelineTargetsAdapter adapter =
                new PipelineTargetsAdapter(jpaRepository, Clock.fixed(FIXED_INSTANT, ZoneOffset.UTC));
        when(jpaRepository.saveAndFlush(any(PipelineTargetEntity.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));

        final PipelineTarget saved = adapter.save(new PipelineTarget(
                null, "Jenkins", PipelineTargetKind.JENKINS, "owner/repo", "grade.yml", "main",
                "https://jenkins.example", "env:JENKINS_TOKEN", null, null,
                true, false, null, null, "admin-1"));

        assertThat(saved.updatedAt()).isEqualTo(FIXED_INSTANT);
        assertThat(saved.createdAt()).isEqualTo(FIXED_INSTANT);
    }
}
