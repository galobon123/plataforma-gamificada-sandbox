package ar.edu.utn.frc.tup.p4.grading.adapter;

import ar.edu.utn.frc.tup.p4.grading.domain.config.GradingConfigParser;
import ar.edu.utn.frc.tup.p4.grading.domain.config.GradingProfileLimitPolicy;
import ar.edu.utn.frc.tup.p4.grading.domain.config.GradingYamlParser;
import ar.edu.utn.frc.tup.p4.grading.domain.port.GradingProfileCatalog;
import ar.edu.utn.frc.tup.p4.grading.usecase.ValidateGradingConfig;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Spring configuration providing grading parser and policy domain beans.
 */
@Configuration
public class GradingConfiguration {

    /**
     * @param catalog grading profile catalog port
     * @return default grading profile limit policy bean
     */
    @Bean
    public GradingProfileLimitPolicy gradingProfileLimitPolicy(final GradingProfileCatalog catalog) {
        return new GradingProfileLimitPolicy(catalog);
    }

    /**
     * @param policy grading profile limit policy
     * @return reusable grading YAML parser bean
     */
    @Bean
    public GradingYamlParser gradingYamlParser(final GradingProfileLimitPolicy policy) {
        return new GradingYamlParser(policy);
    }

    /**
     * @param parser the parser the dispatch uses
     * @param policy grading profile limit policy
     * @return the dry grading.yml validation use case
     */
    @Bean
    public ValidateGradingConfig validateGradingConfig(final GradingConfigParser parser,
                                                       final GradingProfileLimitPolicy policy) {
        return new ValidateGradingConfig(parser, policy);
    }

}
