package ar.edu.utn.frc.tup.p4.grading.adapter.jenkins;

import ar.edu.utn.frc.tup.p4.grading.adapter.jenkins.JenkinsDispatchRepository.Dispatch;
import ar.edu.utn.frc.tup.p4.security.agent.jobtoken.AgentRunIdentityResolver;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.util.Optional;

/**
 * The run identity of a Jenkins job: {@code jenkins:<job>#<build>}, the value
 * stored as workflow_run_id at dispatch. Replaces the default resolver while
 * Jenkins is enabled.
 */
@Component
@ConditionalOnProperty(name = "app.jenkins.enabled", havingValue = "true")
public final class JenkinsRunIdentityResolver implements AgentRunIdentityResolver {

    /** Dispatch records. */
    private final JenkinsDispatchRepository repository;

    /**
     * @param jdbc JDBC template
     */
    @Autowired
    public JenkinsRunIdentityResolver(final JdbcTemplate jdbc) {
        this(new JenkinsDispatchRepository(jdbc));
    }

    /**
     * @param dispatches dispatch records
     */
    public JenkinsRunIdentityResolver(final JenkinsDispatchRepository dispatches) {
        this.repository = dispatches;
    }

    /**
     * @param jobId the job the token is bound to
     * @return {@code jenkins:<job>#<build>}, empty until the build number is known
     */
    @Override
    public Optional<String> runIdFor(final long jobId) {
        return repository.find(jobId).map(Dispatch::runId);
    }
}
