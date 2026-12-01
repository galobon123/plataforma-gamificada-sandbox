package ar.edu.utn.frc.tup.p4.grading.adapter.github;

import ar.edu.utn.frc.tup.p4.grading.domain.DispatchReceipt;
import ar.edu.utn.frc.tup.p4.grading.domain.GradingJob;
import ar.edu.utn.frc.tup.p4.grading.domain.port.CredentialResolver;
import ar.edu.utn.frc.tup.p4.grading.domain.port.DispatchInProgressException;
import ar.edu.utn.frc.tup.p4.grading.domain.port.GradingPipeline;
import ar.edu.utn.frc.tup.p4.grading.domain.port.PermanentDispatchException;
import ar.edu.utn.frc.tup.p4.grading.domain.port.TransientDispatchException;
import ar.edu.utn.frc.tup.p4.grading.domain.target.CredentialUnavailableException;
import ar.edu.utn.frc.tup.p4.grading.domain.target.PipelineTarget;
import ar.edu.utn.frc.tup.p4.grading.domain.target.PipelineTargetKind;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionOperations;
import org.springframework.transaction.support.TransactionTemplate;

import java.io.IOException;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * GitHub Actions implementation of {@link GradingPipeline}.
 * Uses java.net.http.HttpClient as the underlying client.
 * Every dispatch takes repo, workflow, ref and token from the job's
 * own {@link PipelineTarget} (HU-10.2-T2), never from configuration.
 * The API base URL comes from {@code app.github.api-base-url} (issue #470).
 */
@Component
@SuppressWarnings("PMD.GodClass")
public final class GitHubActionsGrader implements GradingPipeline {

    /** Logger. */
    private static final Logger LOG = LoggerFactory.getLogger(GitHubActionsGrader.class);

    /** Http client. */
    private final HttpClient httpClient;
    /** Resolves the symbolic credential reference of the destination. */
    private final CredentialResolver credentials;
    /** Dispatch records. */
    private final GitHubDispatchRepository repository;
    /** Builds the requests and reads the responses of the GitHub API. */
    private final GitHubActionsHttp http;
    /** Transaction operations for isolated dispatch records (HU-10.2, issue #551). */
    private final TransactionOperations tx;

    /** Default timeout. */
    private static final Duration DEFAULT_TIMEOUT = Duration.ofSeconds(10);

    /** Retryable 4xx (timeout, rate limit); other 4xx are permanent. */
    private static final Set<Integer> TRANSIENT_CLIENT_STATUS_CODES = Set.of(408, 429);
    /** First server error: 5xx may clear by itself. */
    private static final int HTTP_SERVER_ERROR = 500;

    /** First client error status. */
    private static final int HTTP_CLIENT_ERROR = 400;
    /** Http success min. */
    private static final int HTTP_SUCCESS_MIN = 200;
    /** Http success bound. */
    private static final int HTTP_SUCCESS_BOUND = 300;

    /** HTTP Forbidden. */
    private static final int HTTP_FORBIDDEN = 403;

    /** HTTP Bad Request. */
    private static final int HTTP_BAD_REQUEST = 400;

    /** Default GitHub API base URL, used when none is configured. */
    private static final String DEFAULT_API_BASE_URL = "https://api.github.com";

    /**
     * Autowired constructor for Spring application context.
     *
     * @param credentialResolver resolves the target's credential reference
     * @param jdbc jdbc template
     * @param manager transaction manager for isolated dispatch transactions (issue #551)
     * @param apiBaseUrl the GitHub API base URL
     * @param allowInsecureHttp whether an http:// base URL is accepted
     */
    @Autowired
    public GitHubActionsGrader(final CredentialResolver credentialResolver, final JdbcTemplate jdbc,
            final PlatformTransactionManager manager,
            @Value("${app.github.api-base-url:" + DEFAULT_API_BASE_URL + "}") final String apiBaseUrl,
            @Value("${app.github.allow-insecure-http:false}") final boolean allowInsecureHttp) {
        this(HttpClient.newBuilder().connectTimeout(DEFAULT_TIMEOUT).build(),
                credentialResolver, jdbc, newTransactions(manager), apiBaseUrl, allowInsecureHttp);
    }

    /**
     * Constructor without transaction manager for API base URL configuration.
     *
     * @param credentialResolver resolves the target's credential reference
     * @param jdbc jdbc template
     * @param apiBaseUrl the GitHub API base URL
     * @param allowInsecureHttp whether an http:// base URL is accepted
     */
    public GitHubActionsGrader(final CredentialResolver credentialResolver, final JdbcTemplate jdbc,
            final String apiBaseUrl, final boolean allowInsecureHttp) {
        this(HttpClient.newBuilder().connectTimeout(DEFAULT_TIMEOUT).build(),
                credentialResolver, jdbc, TransactionOperations.withoutTransaction(), apiBaseUrl, allowInsecureHttp);
    }

    /**
     * Constructor with transaction manager for isolated dispatch transactions.
     *
     * @param credentialResolver resolves the target's credential reference
     * @param jdbc jdbc template
     * @param manager transaction manager for isolated dispatch transactions (issue #551)
     */
    public GitHubActionsGrader(final CredentialResolver credentialResolver, final JdbcTemplate jdbc,
            final PlatformTransactionManager manager) {
        this(HttpClient.newBuilder().connectTimeout(DEFAULT_TIMEOUT).build(),
                credentialResolver, jdbc, manager);
    }

    /**
     * Master constructor.
     *
     * @param client http client
     * @param credentialResolver resolves the target's credential reference
     * @param jdbc jdbc template
     * @param transactions transaction operations
     * @param apiBaseUrl the GitHub API base URL
     * @param allowInsecureHttp whether an http:// base URL is accepted
     */
    GitHubActionsGrader(final HttpClient client, final CredentialResolver credentialResolver,
            final JdbcTemplate jdbc, final TransactionOperations transactions,
            final String apiBaseUrl, final boolean allowInsecureHttp) {
        this.httpClient = Objects.requireNonNull(client, "client");
        this.credentials = Objects.requireNonNull(credentialResolver, "credentials");
        this.repository = new GitHubDispatchRepository(jdbc);
        this.http = new GitHubActionsHttp(apiBaseUrl, allowInsecureHttp);
        this.tx = Objects.requireNonNull(transactions, "transactions");
    }

    /**
     * Constructor with custom API base URL configuration.
     *
     * @param client http client
     * @param credentialResolver resolves the target's credential reference
     * @param jdbc jdbc template
     * @param apiBaseUrl the GitHub API base URL
     * @param allowInsecureHttp whether an http:// base URL is accepted
     */
    public GitHubActionsGrader(final HttpClient client, final CredentialResolver credentialResolver,
            final JdbcTemplate jdbc, final String apiBaseUrl, final boolean allowInsecureHttp) {
        this(client, credentialResolver, jdbc, TransactionOperations.withoutTransaction(),
                apiBaseUrl, allowInsecureHttp);
    }

    /**
     * Constructor with transaction manager (client based) for issue #551.
     *
     * @param client http client
     * @param credentialResolver resolves the target's credential reference
     * @param jdbc jdbc template
     * @param manager transaction manager for isolated dispatch transactions
     */
    public GitHubActionsGrader(final HttpClient client, final CredentialResolver credentialResolver,
            final JdbcTemplate jdbc, final PlatformTransactionManager manager) {
        this(client, credentialResolver, jdbc, newTransactions(manager), DEFAULT_API_BASE_URL, false);
    }

    /**
     * Package-private constructor for transaction-controlled tests.
     *
     * @param client http client
     * @param credentialResolver resolves the target's credential reference
     * @param jdbc jdbc template
     * @param transactions transaction operations
     */
    GitHubActionsGrader(final HttpClient client, final CredentialResolver credentialResolver,
            final JdbcTemplate jdbc, final TransactionOperations transactions) {
        this(client, credentialResolver, jdbc, transactions, DEFAULT_API_BASE_URL, false);
    }

    /**
     * Constructor without transaction management (client based).
     *
     * @param client http client
     * @param credentialResolver resolves the target's credential reference
     * @param jdbc jdbc template
     */
    public GitHubActionsGrader(final HttpClient client, final CredentialResolver credentialResolver,
            final JdbcTemplate jdbc) {
        this(client, credentialResolver, jdbc, TransactionOperations.withoutTransaction(),
                DEFAULT_API_BASE_URL, false);
    }

    @Override
    public DispatchReceipt dispatch(final GradingJob job, final PipelineTarget target) {
        if (target.kind() != PipelineTargetKind.GITHUB_ACTIONS) {
            throw new PermanentDispatchException(
                    "Target " + target.name() + " is not a GitHub Actions destination");
        }
        final String token;
        try {
            token = credentials.resolve(target.credentialRef());
        } catch (final CredentialUnavailableException ex) {
            throw new TransientDispatchException(ex.getMessage(), ex);
        }
        final String jobId = String.valueOf(job.getJobId());
        final Optional<String> existingRunId = tx != null ? tx.execute(status -> claim(jobId)) : Optional.empty();
        if (existingRunId != null && existingRunId.isPresent()) {
            return new DispatchReceipt(existingRunId.get());
        }
        return performDispatchRequest(jobId, target, token);
    }

    private Optional<String> claim(final String jobId) {
        if (repository.insertIfAbsent(jobId)) {
            return Optional.empty();
        }
        final Optional<String> existingId = repository.findRunId(jobId);
        if (existingId.isPresent()) {
            LOG.info("GradingJob {} already dispatched to GitHub, skipping duplicate dispatch", jobId);
            return existingId;
        }
        if (!repository.reclaimExpired(jobId)) {
            LOG.info("GradingJob {} dispatch is currently in flight by another process", jobId);
            throw new DispatchInProgressException(
                    "GradingJob " + jobId + " dispatch is currently in flight", repository.remainingLease(jobId));
        }
        LOG.warn("GradingJob {} dispatch lease expired, reclaimed dispatch", jobId);
        return Optional.empty();
    }

    private DispatchReceipt performDispatchRequest(final String jobId, final PipelineTarget target,
                                                   final String token) {
        final HttpRequest request = http.dispatchRequest(jobId, target, token);
        final HttpResponse<String> response;
        try {
            response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new TransientDispatchException("Failed to dispatch to GitHub Actions due to network error", e);
        } catch (IOException e) {
            throw new TransientDispatchException("Failed to dispatch to GitHub Actions due to network error", e);
        }
        final int statusCode = response.statusCode();
        if (statusCode >= HTTP_SUCCESS_MIN && statusCode < HTTP_SUCCESS_BOUND) {
            final String workflowRunId = http.parseRunId(response.body());
            recordRunId(jobId, workflowRunId, target.repo());
            return new DispatchReceipt(workflowRunId);
        }
        throw dispatchExceptionFor(response);
    }

    private void recordRunId(final String jobId, final String workflowRunId, final String repo) {
        if (workflowRunId != null) {
            tx.executeWithoutResult(status -> repository.saveRunId(jobId, workflowRunId, repo));
        } else {
            LOG.warn("GradingJob {} was accepted but GitHub returned no workflow_run_id: "
                    + "cancel will be a no-op and no run can claim it until the DISPATCHED watchdog acts", jobId);
        }
    }

    private RuntimeException dispatchExceptionFor(final HttpResponse<String> response) {
        final int statusCode = response.statusCode();
        if (statusCode == HTTP_FORBIDDEN) {
            if (http.isSecondaryRateLimited(response)) {
                final Long retryAfterSeconds = http.retryAfterSeconds(response);
                return new TransientDispatchException(
                        withRetryAfter("GitHub rate limit exceeded", retryAfterSeconds), retryAfterSeconds);
            }
            return new PermanentDispatchException("GitHub rejected the dispatch with 403");
        }
        final boolean clientError = statusCode >= HTTP_CLIENT_ERROR && statusCode < HTTP_SERVER_ERROR;
        if (!clientError || TRANSIENT_CLIENT_STATUS_CODES.contains(statusCode)) {
            final Long retryAfterSeconds = http.retryAfterSeconds(response);
            return new TransientDispatchException(withRetryAfter(
                    "GitHub could not take the dispatch, may be transient: " + statusCode, retryAfterSeconds),
                    retryAfterSeconds);
        }
        return new PermanentDispatchException("GitHub rejected the dispatch with " + statusCode);
    }

    private static String withRetryAfter(final String message, final Long retryAfterSeconds) {
        return retryAfterSeconds == null ? message : message + " (Retry-After: " + retryAfterSeconds + ")";
    }

    @Override
    public void cancel(final long jobId, final PipelineTarget target) {
        captureRun(jobId, target).run();
    }

    /**
     * Captures the workflow run id and the repository recorded now; the returned cancellation cancels that run
     * even if the record changes afterwards.
     *
     * @param jobId grading job
     * @param target destination the job was dispatched to
     * @return the best-effort cancellation of the captured run
     */
    @Override
    public Runnable captureRun(final long jobId, final PipelineTarget target) {
        final String idStr = String.valueOf(jobId);
        final Optional<String> recordedRunId = repository.findRunId(idStr);
        if (recordedRunId.isEmpty()) {
            return () -> LOG.warn("Cannot cancel GradingJob {}: No workflow_run_id recorded", idStr);
        }
        final String runId = recordedRunId.get();
        final String repo = repository.findRepo(idStr).orElse(target.repo());
        return () -> cancelRun(idStr, runId, repo, target);
    }

    private void cancelRun(final String idStr, final String runId, final String repo, final PipelineTarget target) {
        if (!repo.equals(target.repo())) {
            LOG.info("GradingJob {} was dispatched on {}, the destination now points to {}: "
                    + "cancelling on the dispatched repository", idStr, repo, target.repo());
        }
        final String token;
        try {
            token = credentials.resolve(target.credentialRef());
        } catch (final CredentialUnavailableException ex) {
            LOG.warn("Cannot cancel GradingJob {}: {}", idStr, ex.getMessage());
            return;
        }
        final HttpRequest request;
        try {
            // Use overload that receives explicit repo name
            request = http.cancelRequest(repo, runId, token);
        } catch (IllegalArgumentException e) {
            LOG.error("Cannot build the cancel request for run_id {}", runId, e);
            return;
        }
        try {
            HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() >= HTTP_BAD_REQUEST) {
                LOG.warn("Failed to cancel workflow run {}: HTTP {}", runId, response.statusCode());
            } else {
                LOG.info("Successfully requested cancellation for workflow run {}", runId);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            LOG.warn("Cancel failed due to interruption for workflow run {}", runId, e);
        } catch (IOException e) {
            LOG.warn("Cancel failed due to IO error for workflow run {}", runId, e);
        }
    }

    private static TransactionOperations newTransactions(final PlatformTransactionManager manager) {
        final TransactionTemplate template = new TransactionTemplate(
                Objects.requireNonNull(manager, "transactionManager"));
        template.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        return template;
    }

    @Override
    public PipelineTargetKind kind() {
        return PipelineTargetKind.GITHUB_ACTIONS;
    }
}
