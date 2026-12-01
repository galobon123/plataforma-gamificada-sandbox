package ar.edu.utn.frc.tup.p4.runner.limits;

/**
 * A parsed limit value from cgroup.
 *
 * @param <T> the type of the limit
 */
public interface LimitValue<T> {
    /**
     * A limit is in place.
     *
     * @param value the limit value
     * @param <T>   the type
     */
    record Limited<T>(T value) implements LimitValue<T> {
    }

    /**
     * No limit is in place (e.g. "max").
     *
     * @param <T> the type
     */
    record Unlimited<T>() implements LimitValue<T> {
    }

    /**
     * The limit could not be determined.
     *
     * @param reason why it could not be determined
     * @param <T>    the type
     */
    record Unknown<T>(String reason) implements LimitValue<T> {
    }
}
