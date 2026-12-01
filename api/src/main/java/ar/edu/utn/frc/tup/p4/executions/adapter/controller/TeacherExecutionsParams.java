package ar.edu.utn.frc.tup.p4.executions.adapter.controller;

import ar.edu.utn.frc.tup.p4.executions.domain.ExecutionSearchCriteria;
import ar.edu.utn.frc.tup.p4.executions.domain.ExecutionStatus;
import ar.edu.utn.frc.tup.p4.shared.TestsScope;
import io.swagger.v3.oas.annotations.Parameter;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.BindParam;

import java.time.Instant;

/**
 * Query parameters of the teacher list, bound by name so the wire keeps {@code snake_case}.
 * A record because the list takes eight parameters, more than a method signature allows.
 * @param testsRepo private tests repository in {@code owner/repo} format
 * @param testsPath relative path to {@code grading.yml}
 * @param status public status to keep, optional
 * @param from lower bound of the creation time, inclusive, optional
 * @param to upper bound of the creation time, exclusive, optional
 * @param attemptId exact attempt identifier, optional
 * @param page zero-based page, {@code 0} when absent
 * @param size page size, {@code 20} when absent
 */
public record TeacherExecutionsParams(
        @Parameter(name = "tests_repo", required = true)
        @BindParam("tests_repo")
        @NotBlank @Size(max = TestsScope.REPO_MAX_LENGTH) @Pattern(regexp = TestsScope.REPO_PATTERN)
        String testsRepo,
        @Parameter(name = "tests_path", required = true)
        @BindParam("tests_path")
        @NotBlank @Size(max = TestsScope.TESTS_PATH_MAX_LENGTH) @Pattern(regexp = TestsScope.TESTS_PATH_PATTERN)
        String testsPath,
        ExecutionStatus status,
        @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant from,
        @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant to,
        @Parameter(name = "attempt_id")
        @BindParam("attempt_id")
        @Size(min = 1, max = TeacherExecutionsParams.ATTEMPT_ID_MAX_LENGTH) String attemptId,
        @Min(0) Integer page,
        @Min(1) @Max(TeacherExecutionsParams.MAX_PAGE_SIZE) Integer size) {

    /** Longest accepted {@code attempt_id}. */
    static final int ATTEMPT_ID_MAX_LENGTH = 100;

    /** Largest page a teacher can ask for. */
    static final int MAX_PAGE_SIZE = 100;

    /** Page size when the caller gives none. */
    private static final int DEFAULT_PAGE_SIZE = 20;

    /** @return the requested page, {@code 0} when absent */
    int pageNumber() {
        return page == null ? 0 : page;
    }

    /** @return the requested size, {@code 20} when absent */
    int pageSize() {
        return size == null ? DEFAULT_PAGE_SIZE : size;
    }

    /** @return the filters of the search */
    ExecutionSearchCriteria criteria() {
        return new ExecutionSearchCriteria(testsRepo, testsPath, status, from, to, attemptId);
    }
}
