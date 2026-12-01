package ar.edu.utn.frc.tup.p4.grading.domain.composition;

/**
 * One stack of the web stack contract ({@code test-fixtures/fullstack/web-stacks-v1.json}): what the api needs to
 * decide how a job is run. Commands, ports and readiness belong to the grader agent, not to the api.
 *
 * @param id stable stack id, as it travels in {@code stack_id}
 * @param technologyId {@code java} or {@code csharp}
 * @param mode {@code CONSOLE} or {@code HTTP_SERVICE}
 * @param gradingProfile id of the grading profile that runs the stack
 * @param status {@code LEGACY} or {@code PLANNED}; informative, it does not gate anything
 */
public record WebStack(String id, String technologyId, String mode, String gradingProfile, String status) {

    /** Mode of a stack whose student code is a started HTTP service. */
    public static final String HTTP_SERVICE = "HTTP_SERVICE";

    /**
     * @return whether the student code is a service the runner must start and probe
     */
    public boolean isService() {
        return HTTP_SERVICE.equals(mode);
    }
}
