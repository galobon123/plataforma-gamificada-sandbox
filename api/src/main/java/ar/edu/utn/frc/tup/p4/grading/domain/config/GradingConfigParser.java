package ar.edu.utn.frc.tup.p4.grading.domain.config;

import java.io.InputStream;
import java.io.Reader;

/**
 * Reusable contract for parsing and validating grading.yml specifications.
 */
public interface GradingConfigParser {

    /**
     * Parses and validates raw YAML content using default limits.
     *
     * @param yamlContent YAML string to parse and validate
     * @return validated grading configuration
     * @throws GradingParseException if syntax or validation fails
     */
    GradingConfig validateAndParse(String yamlContent);

    /**
     * Parses and validates YAML content using custom limits.
     *
     * @param yamlContent YAML string to parse and validate
     * @param policy custom profile limits policy
     * @return validated grading configuration
     * @throws GradingParseException if syntax or validation fails
     */
    GradingConfig validateAndParse(String yamlContent, GradingProfileLimitPolicy policy);

    /**
     * Parses and validates YAML from an input stream using default limits.
     *
     * @param inputStream input stream containing YAML
     * @return validated grading configuration
     * @throws GradingParseException if syntax or validation fails
     */
    GradingConfig validateAndParse(InputStream inputStream);

    /**
     * Parses and validates YAML stream using custom limits.
     *
     * @param inputStream input stream containing YAML
     * @param policy custom profile limits policy
     * @return validated grading configuration
     * @throws GradingParseException if syntax or validation fails
     */
    GradingConfig validateAndParse(InputStream inputStream, GradingProfileLimitPolicy policy);

    /**
     * Parses and validates YAML from a reader using default limits.
     *
     * @param reader reader containing YAML
     * @return validated grading configuration
     * @throws GradingParseException if syntax or validation fails
     */
    GradingConfig validateAndParse(Reader reader);

    /**
     * Parses and validates YAML reader using custom limits.
     *
     * @param reader reader containing YAML
     * @param policy custom profile limits policy
     * @return validated grading configuration
     * @throws GradingParseException if syntax or validation fails
     */
    GradingConfig validateAndParse(Reader reader, GradingProfileLimitPolicy policy);

    /**
     * Parses stored YAML without live catalog validation.
     *
     * @param yamlContent stored YAML string
     * @return validated grading configuration
     * @throws GradingParseException if parsing fails
     */
    GradingConfig parseStored(String yamlContent);


    /**
     * Creates a new parser instance with custom profile limits.
     *
     * @param policy custom profile limits policy
     * @return a configured {@link GradingConfigParser}
     */
    static GradingConfigParser withPolicy(final GradingProfileLimitPolicy policy) {
        return new GradingYamlParser(policy);
    }
}
