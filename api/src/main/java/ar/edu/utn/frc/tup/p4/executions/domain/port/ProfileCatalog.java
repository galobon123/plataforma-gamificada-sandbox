package ar.edu.utn.frc.tup.p4.executions.domain.port;

import java.util.Set;

/**
 * Port exposing the active execution profiles from the database catalog
 * (HU-8.2-T2). Validates the {@code profile_id} on the {@code source}
 * admission path (HU-1.1) and feeds the readiness indicator (T-09-02).
 */
public interface ProfileCatalog {

    /**
     * @param profileId profile identifier to verify
     * @return {@code true} if the profile exists and is active
     */
    boolean supports(String profileId);

    /**
     * Active profile identifiers exposed for the readiness health check
     * (T-09-02, CA5 of HU-09, Taiga #1399).
     * @return active profile ids; never {@code null}, unmodifiable and
     *         without {@code null} elements
     */
    Set<String> supportedProfiles();
}
