package ar.edu.utn.frc.tup.p4.grading.adapter.persistence;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.stereotype.Repository;

import java.util.List;

/**
 * Spring Data JPA repository for {@link GradingProfileEntity}.
 */
@Repository
public interface GradingProfileRepository extends JpaRepository<GradingProfileEntity, String> {

    /**
     * Finds all profiles ordered by id ascending.
     *
     * @return list of profiles
     */
    List<GradingProfileEntity> findAllByOrderByIdAsc();

    /**
     * Finds all active profiles ordered by id ascending.
     *
     * @return list of active profiles
     */
    List<GradingProfileEntity> findByActiveTrueOrderByIdAsc();

    /**
     * Tells whether an active profile with the given id exists.
     *
     * @param id profile id
     * @return {@code true} when the profile exists and is active
     */
    boolean existsByIdAndActiveTrue(String id);

    /**
     * Lists the ids of the active profiles, without loading the rows.
     *
     * @return active profile ids
     */
    @Query("SELECT p.id FROM GradingProfileEntity p WHERE p.active = true")
    List<String> findActiveIds();
}
