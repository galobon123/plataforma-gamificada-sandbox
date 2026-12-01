package ar.edu.utn.frc.tup.p4.agent.config;

/** The agent environment is missing or has an invalid value. */
public final class AgentConfigException extends Exception {

    private static final long serialVersionUID = 1L;

    /**
     * Creates the exception.
     *
     * @param message names the variable; never contains its value
     */
    public AgentConfigException(String message) {
        super(message);
    }

    /**
     * Creates the exception with what caused it.
     *
     * @param message names the variable; never contains its value
     * @param cause   the underlying failure
     */
    public AgentConfigException(String message, Throwable cause) {
        super(message, cause);
    }
}
