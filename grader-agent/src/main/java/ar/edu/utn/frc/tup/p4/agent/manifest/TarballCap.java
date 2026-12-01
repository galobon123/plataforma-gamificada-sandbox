package ar.edu.utn.frc.tup.p4.agent.manifest;

import java.util.OptionalLong;

/** Reads the optional tarball cap of the manifest and keeps it in range. */
final class TarballCap {

    /** The key of the cap in the limits object. */
    private static final String KEY = "max_tarball_bytes";

    private TarballCap() {
    }

    /**
     * Reads the cap from the limits object.
     *
     * @param limits the {@code runner.limits} object
     * @return the cap, empty when absent
     * @throws ManifestException if it is not a whole number or out of range
     */
    static OptionalLong read(Fields limits) throws ManifestException {
        OptionalLong cap = limits.wholeOptional(KEY);
        // The ceiling is the agent's own; the default cap is not a bound here.
        if (cap.isPresent() && cap.getAsLong() < ManifestRunner.MIN_TARBALL_BYTES) {
            throw new ManifestException("runner.limits." + KEY + " must be positive");
        }
        if (cap.isPresent() && cap.getAsLong() > ManifestRunner.MAX_TARBALL_BYTES) {
            throw new ManifestException(
                    "runner.limits." + KEY + " must be at most " + ManifestRunner.MAX_TARBALL_BYTES);
        }
        return cap;
    }
}
