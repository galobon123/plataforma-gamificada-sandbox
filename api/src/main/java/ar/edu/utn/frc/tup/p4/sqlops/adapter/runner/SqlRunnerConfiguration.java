package ar.edu.utn.frc.tup.p4.sqlops.adapter.runner;

import ar.edu.utn.frc.tup.p4.agent.run.DockerClients;
import ar.edu.utn.frc.tup.p4.agent.run.DockerEngine;
import ar.edu.utn.frc.tup.p4.agent.run.RunException;
import ar.edu.utn.frc.tup.p4.agent.run.RunnerContainer;
import ar.edu.utn.frc.tup.p4.agent.run.SqlContainerExecutor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Docker capabilities exist only in the dedicated opt-in worker process. */
@Configuration
@ConditionalOnProperty(name = "app.sql.worker-enabled", havingValue = "true")
public class SqlRunnerConfiguration {
    /**
     * @return supervised lifecycle clients
     * @throws RunException for an invalid daemon endpoint */
    @Bean(destroyMethod = "close")
    public DockerEngine sqlDockerEngine() throws RunException {
        return DockerClients.connect();
    }

    /**
     * @param engine lifecycle clients
     * @return image-only SQL execution */
    @Bean
    @ConditionalOnMissingBean(SqlContainerExecutor.class)
    public SqlContainerExecutor sqlContainerExecutor(DockerEngine engine) {
        return new SqlContainerExecutor(new RunnerContainer(engine, System.err));
    }
}
