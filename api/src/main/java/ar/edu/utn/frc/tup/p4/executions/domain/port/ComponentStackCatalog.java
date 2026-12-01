package ar.edu.utn.frc.tup.p4.executions.domain.port;

/**
 * The stack ids a component of a composition can be built with. The execution request carries them as received from
 * Practical; this port lets admission refuse an id outside the contract without depending on the grading module.
 */
public interface ComponentStackCatalog {

    /**
     * @param stackId a stack id, as received
     * @return whether the contract lists that exact id
     */
    boolean isKnown(String stackId);
}
