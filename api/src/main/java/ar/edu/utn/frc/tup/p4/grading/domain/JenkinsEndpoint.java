package ar.edu.utn.frc.tup.p4.grading.domain;

/**
 * Where and how to call one Jenkins controller.
 *
 * @param baseUrl controller URL without trailing slash
 * @param jobName full job name, one path segment per folder
 * @param user Jenkins user of the API token
 * @param apiToken Jenkins API token, a secret
 */
public record JenkinsEndpoint(String baseUrl, String jobName, String user, String apiToken) {

    /** @return string representation excluding the token */
    @Override
    public String toString() {
        return "JenkinsEndpoint{baseUrl='" + baseUrl + "', jobName='" + jobName + "', user='" + user
                + "', apiToken='***'}";
    }
}
