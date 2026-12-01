package ar.edu.utn.frc.tup.p4.grading.adapter.jenkins;

import ar.edu.utn.frc.tup.p4.grading.adapter.jenkins.JenkinsDispatchRepository.Dispatch;
import ar.edu.utn.frc.tup.p4.grading.domain.DispatchReceipt;
import ar.edu.utn.frc.tup.p4.grading.domain.target.PipelineTargetKind;
import ar.edu.utn.frc.tup.p4.grading.domain.GradingJob;
import ar.edu.utn.frc.tup.p4.grading.domain.port.GradingPipeline;
import ar.edu.utn.frc.tup.p4.grading.domain.JenkinsEndpoint;
import ar.edu.utn.frc.tup.p4.grading.domain.port.JenkinsEndpointResolver;
import ar.edu.utn.frc.tup.p4.grading.domain.port.PermanentDispatchException;
import ar.edu.utn.frc.tup.p4.grading.domain.port.DispatchInProgressException;
import ar.edu.utn.frc.tup.p4.grading.domain.target.PipelineTarget;
import ar.edu.utn.frc.tup.p4.security.agent.jobtoken.JobTokenIssuer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionOperations;
import org.springframework.transaction.support.TransactionTemplate;

import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Jenkins implementation of {@link GradingPipeline}: triggers jobs with
 * per-job tokens, follows queue items to builds, and cancels either.
 * Job tokens and Authorization headers are never logged, put in URLs,
 * or included in exceptions. {@link #dispatch(GradingJob, PipelineTarget)}
 * documents known limits; timeout cancellations reach PipelineRouter, which
 * selects CI by executor_kind.
 */
@Component
@ConditionalOnProperty(name = "app.jenkins.enabled", havingValue = "true")
@EnableConfigurationProperties({JenkinsProperties.class, JenkinsTimeouts.class})
public final class JenkinsGrader implements GradingPipeline {

    /** Logger. */
    private static final Logger LOG = LoggerFactory.getLogger(JenkinsGrader.class);
    /** Status of a created queue item. */
    private static final int HTTP_CREATED = 201;
    /** Too many requests. */
    private static final int HTTP_TOO_MANY = 429;
    /** Service unavailable. */
    private static final int HTTP_UNAVAILABLE = 503;
    /** First server error. */
    private static final int HTTP_SERVER_ERROR = 500;
    /** First client error. */
    private static final int HTTP_CLIENT_ERROR = 400;

    /** Authenticated calls to Jenkins. */
    private final JenkinsHttp jenkins;
    /** Chooses the Jenkins of each job. */
    private final JenkinsEndpointResolver endpoints;
    /** Dispatch records. */
    private final JenkinsDispatchRepository repository;
    /** Per-job token issuer. */
    private final JobTokenIssuer tokenIssuer;
    /** Runs a step in its own transaction. */
    private final TransactionOperations tx;

    /**
     * @param resolver chooses the Jenkins of each job
     * @param timeouts HTTP timeouts and queue waits
     * @param jdbc JDBC template
     * @param issuer per-job token issuer
     * @param txManager transaction manager, each step commits on its own
     */
    @Autowired
    public JenkinsGrader(final JenkinsEndpointResolver resolver, final JenkinsTimeouts timeouts,
                         final JdbcTemplate jdbc, final JobTokenIssuer issuer,
                         final PlatformTransactionManager txManager) {
        this(new JenkinsHttp(HttpClient.newBuilder().connectTimeout(timeouts.connectTimeout()).build(),
                timeouts, Clock::systemUTC), resolver, new JenkinsDispatchRepository(jdbc), issuer,
                newTransactions(txManager));
    }

    /**
     * @param http authenticated calls to Jenkins
     * @param resolver chooses the Jenkins of each job
     * @param dispatches dispatch records
     * @param issuer per-job token issuer
     * @param transactions runs a step in a transaction of its own
     */
    public JenkinsGrader(final JenkinsHttp http, final JenkinsEndpointResolver resolver,
                         final JenkinsDispatchRepository dispatches, final JobTokenIssuer issuer,
                         final TransactionOperations transactions) {
        this.jenkins = http;
        this.endpoints = resolver;
        this.repository = dispatches;
        this.tokenIssuer = issuer;
        this.tx = transactions;
    }

    /**
     * Triggers the build once and follows its queue item. Limits: a lost response
     * can duplicate the build after the 5-minute lease; only 429/503 free the claim.
     *
     * @param job grading job
     * @param target destination of the dispatch (HU-10.2-T2)
     * @return receipt {@code jenkins:<job>#<build>}, null id if the item expired
     */
    @Override
    public DispatchReceipt dispatch(final GradingJob job, final PipelineTarget target) {
        return dispatch(job, target, null);
    }

    /**
     * Same as {@link #dispatch(GradingJob, PipelineTarget)} for a job whose per-job token must outlive its whole
     * run: the token is sized by the run budget, on the first claim and on a reclaim of an expired lease alike.
     *
     * @param job grading job
     * @param target destination of the dispatch (HU-10.2-T2)
     * @param runBudgetSec the longest the run may take in seconds, or null for a job with the default lifetime
     * @return receipt {@code jenkins:<job>#<build>}, null id if the item expired
     */
    @Override
    public DispatchReceipt dispatch(final GradingJob job, final PipelineTarget target,
                                    final Integer runBudgetSec) {
        final long jobId = job.getJobId();
        final Claim claim = tx.execute(status -> claim(job, target, runBudgetSec));
        final JenkinsEndpoint endpoint = claim.endpoint();
        if (claim.token() == null) {
            return follow(jobId, claim.target(), endpoint, target);
        }
        final HttpResponse<String> response;
        try {
            response = jenkins.send(triggerRequest(jobId, claim, endpoint));
        } catch (PermanentDispatchException e) {
            release(jobId);
            throw e;
        }
        final int status = response.statusCode();
        if (status == HTTP_CREATED) {
            final long queueItem = JenkinsResponses.queueItemOf(response, jobId);
            if (!Boolean.TRUE.equals(tx.execute(s -> repository.saveQueueItem(jobId, queueItem)))) {
                LOG.warn("GradingJob {} already has a queue item, keeping the first one", jobId);
                return new DispatchReceipt(null);
            }
            final Dispatch targetDispatch = claim.target();
            return follow(jobId, new Dispatch(targetDispatch.baseUrl(), targetDispatch.jenkinsJob(),
                    queueItem, null), endpoint, target);
        }
        if (status == HTTP_TOO_MANY || status == HTTP_UNAVAILABLE || status < HTTP_SERVER_ERROR) {
            release(jobId);
        }
        throw JenkinsResponses.rejection(status);
    }

    // A stored dispatch keeps its Jenkins: the current destination is not
    // looked up, and an unresolvable stored one fails (no other Jenkins).
    private Claim claim(final GradingJob job, final PipelineTarget target, final Integer runBudgetSec) {
        final long jobId = job.getJobId();
        final Optional<Dispatch> stored = repository.find(jobId);
        if (stored.isPresent()) {
            return resume(jobId, stored.get(), runBudgetSec);
        }
        final JenkinsEndpoint chosen = target != null
                ? endpoints.resolveTarget(target)
                : endpoints.resolve(job);
        if (repository.insertIfAbsent(jobId, chosen.baseUrl(), chosen.jobName())) {
            return new Claim(new Dispatch(chosen.baseUrl(), chosen.jobName(), null, null),
                    newToken(jobId, runBudgetSec), chosen);
        }
        return resume(jobId, repository.find(jobId).orElseThrow(() -> new DispatchInProgressException(
                "GradingJob " + jobId + " dispatch record is not readable yet")), runBudgetSec);
    }

    private Claim resume(final long jobId, final Dispatch stored, final Integer runBudgetSec) {
        final JenkinsEndpoint endpoint = endpoints.resolveStored(stored.baseUrl(), stored.jenkinsJob());
        if (stored.queueItemId() != null || stored.buildNumber() != null) {
            LOG.info("GradingJob {} already dispatched to Jenkins, following its queue item", jobId);
            return new Claim(stored, null, endpoint);
        }
        if (!repository.reclaimExpired(jobId)) {
            throw new DispatchInProgressException("GradingJob " + jobId + " dispatch is currently in flight",
                    repository.remainingLease(jobId));
        }
        LOG.warn("GradingJob {} dispatch lease expired, reclaimed dispatch", jobId);
        return new Claim(stored, newToken(jobId, runBudgetSec), endpoint);
    }

    // A per-component job runs its components one after another and must post the result before the token
    // expires, queue time included, so its token is sized by the run budget the dispatch carries. Any other job
    // keeps the default lifetime.
    private String newToken(final long jobId, final Integer budget) {
        return budget == null
                ? tokenIssuer.issue(jobId).value()
                : tokenIssuer.issueForRun(jobId, Duration.ofSeconds(budget)).value();
    }

    // Waits a bounded time for the build; a cancelled or expired item ends the job.
    private DispatchReceipt follow(final long jobId, final Dispatch dispatch, final JenkinsEndpoint endpoint,
            final PipelineTarget target) {
        if (dispatch.buildNumber() != null) {
            return new DispatchReceipt(dispatch.runId());
        }
        final Optional<Integer> build;
        try {
            build = jenkins.waitForBuild(jobId, dispatch.baseUrl() + "/queue/item/" + dispatch.queueItemId()
                    + "/api/json", repository.queuedAt(jobId), endpoint);
        } catch (PermanentDispatchException e) {
            cancel(jobId, target);
            throw e;
        }
        build.ifPresent(n -> tx.executeWithoutResult(s -> repository.saveBuildNumber(jobId, n)));
        return new DispatchReceipt(build.map(n -> new Dispatch(dispatch.baseUrl(), dispatch.jenkinsJob(),
                dispatch.queueItemId(), n).runId()).orElse(null));
    }

    // Best effort: never masks the dispatch failure that called it.
    private void release(final long jobId) {
        try {
            tx.executeWithoutResult(status -> {
                repository.release(jobId);
                tokenIssuer.revoke(jobId);
            });
        } catch (RuntimeException e) {
            LOG.warn("Could not release the claim of GradingJob {}: {}", jobId, e.getClass().getSimpleName());
        }
    }

    private static TransactionOperations newTransactions(final PlatformTransactionManager manager) {
        final TransactionTemplate template = new TransactionTemplate(manager);
        template.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        return template;
    }

    /**
     * Best effort: stops the build or drops the queue item, then revokes
     * the job tokens. Never throws.
     *
     * @param jobId grading job
     * @param target destination the job was dispatched to (HU-10.2-T2)
     */
    @Override
    public void cancel(final long jobId, final PipelineTarget target) {
        try {
            cancelRemote(jobId);
        } catch (RuntimeException e) {
            LOG.warn("Cancel of GradingJob {} failed: {}", jobId, e.getClass().getSimpleName());
        } finally {
            revokeTokens(jobId);
        }
    }

    /**
     * Captures the dispatch record and the live token ids of the job now. The returned cancellation stops that
     * build or queue item and revokes only those tokens, so a redispatch issued meanwhile keeps its own.
     *
     * @param jobId grading job
     * @param target destination the job was dispatched to
     * @return the best-effort cancellation of the captured run; it never throws
     */
    @Override
    public Runnable captureRun(final long jobId, final PipelineTarget target) {
        final Optional<Dispatch> dispatch = repository.find(jobId);
        final List<UUID> tokenIds = tokenIssuer.activeTokenIds(jobId);
        return () -> {
            try {
                dispatch.ifPresentOrElse(d -> cancelRemote(jobId, d), () -> LOG.warn(
                        "Cannot cancel GradingJob {}: no Jenkins dispatch recorded", jobId));
            } catch (RuntimeException e) {
                LOG.warn("Cancel of GradingJob {} failed: {}", jobId, e.getClass().getSimpleName());
            } finally {
                revokeTokens(jobId, tokenIds);
            }
        };
    }

    @Override
    public PipelineTargetKind kind() {
        return PipelineTargetKind.JENKINS;
    }

    private void cancelRemote(final long jobId) {
        final Optional<Dispatch> found = repository.find(jobId);
        if (found.isEmpty()) {
            LOG.warn("Cannot cancel GradingJob {}: no Jenkins dispatch recorded", jobId);
            return;
        }
        cancelRemote(jobId, found.get());
    }

    private void cancelRemote(final long jobId, final Dispatch d) {
        final String url;
        if (d.buildNumber() != null) {
            url = d.baseUrl() + JenkinsResponses.jobPath(d.jenkinsJob()) + "/" + d.buildNumber() + "/stop";
        } else if (d.queueItemId() != null) {
            url = d.baseUrl() + "/queue/cancelItem?id=" + d.queueItemId();
        } else {
            LOG.warn("Cannot cancel GradingJob {}: Jenkins has no build or queue item recorded", jobId);
            return;
        }
        final JenkinsEndpoint endpoint = endpoints.resolveStored(d.baseUrl(), d.jenkinsJob());
        final HttpResponse<String> response = jenkins.send(
                jenkins.request(url, endpoint).POST(HttpRequest.BodyPublishers.noBody()).build());
        if (response.statusCode() >= HTTP_CLIENT_ERROR) {
            LOG.warn("Failed to cancel GradingJob {} in Jenkins: HTTP {}", jobId, response.statusCode());
        } else {
            LOG.info("Requested cancellation of GradingJob {} in Jenkins", jobId);
        }
    }

    private void revokeTokens(final long jobId, final List<UUID> tokenIds) {
        try {
            tokenIssuer.revoke(tokenIds);
        } catch (RuntimeException e) {
            LOG.warn("Could not revoke the tokens of GradingJob {}: {}", jobId, e.getClass().getSimpleName());
        }
    }

    private void revokeTokens(final long jobId) {
        try {
            tokenIssuer.revoke(jobId);
        } catch (RuntimeException e) {
            LOG.warn("Could not revoke the tokens of GradingJob {}: {}", jobId, e.getClass().getSimpleName());
        }
    }

    private HttpRequest triggerRequest(final long jobId, final Claim claim, final JenkinsEndpoint endpoint) {
        final Dispatch target = claim.target();
        final String form = "GRADER_JOB_ID=" + jobId + "&GRADER_JOB_TOKEN="
                + URLEncoder.encode(claim.token(), StandardCharsets.UTF_8);
        final String url = target.baseUrl() + JenkinsResponses.jobPath(target.jenkinsJob()) + "/buildWithParameters";
        return jenkins.request(url, endpoint)
                .header("Content-Type", "application/x-www-form-urlencoded")
                .POST(HttpRequest.BodyPublishers.ofString(form)).build();
    }

    /**
     * What the claim transaction hands to the HTTP call.
     * @param target where to dispatch, or the stored dispatch to follow
     * @param token job token, never printed; null when already dispatched
     * @param endpoint Jenkins of the target with its credentials
     */
    private record Claim(Dispatch target, String token, JenkinsEndpoint endpoint) {
        @Override
        public String toString() {
            return "Claim{target=" + target + '}';
        }
    }
}
