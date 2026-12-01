package ar.edu.utn.frc.tup.p4.grading.adapter;

import ar.edu.utn.frc.tup.p4.grading.adapter.persistence.GradingJobRepository;
import ar.edu.utn.frc.tup.p4.grading.domain.port.GradingProfileCatalog;
import ar.edu.utn.frc.tup.p4.grading.domain.port.GradingProfileWriter;
import ar.edu.utn.frc.tup.p4.grading.domain.port.ProfileAuditWriter;
import ar.edu.utn.frc.tup.p4.grading.domain.profile.GradingProfile;
import ar.edu.utn.frc.tup.p4.grading.domain.profile.ProfileAuditEntry;
import ar.edu.utn.frc.tup.p4.grading.domain.profile.ProfileAuditSnapshot;
import ar.edu.utn.frc.tup.p4.shared.errors.ApiException;
import ar.edu.utn.frc.tup.p4.shared.errors.ErrorCode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;

/**
 * Service orchestrating administrative operations on the grading profile catalog (HU-8.2-T1).
 */
@Service
@Transactional
public class GradingProfileAdminService {

    /** Logger for administrative audit events and debug traces. */
    private static final Logger LOGGER = LoggerFactory.getLogger(GradingProfileAdminService.class);

    /** In-flight job states that prevent deactivation or lowering maximum resource limits. */
    private static final List<String> IN_FLIGHT_STATES = List.of("DISPATCHED", "RUNNING");

    /** Key for profile ID parameter in problem details. */
    private static final String PROFILE_ID_PARAM = "profileId";

    /** Read-only catalog port. */
    private final GradingProfileCatalog catalog;

    /** Writer port to persist profile mutations. */
    private final GradingProfileWriter writer;

    /** Repository to query in-flight jobs for the concurrency guard. */
    private final GradingJobRepository jobRepository;

    /** Writer port to persist audit log records (#403). */
    private final ProfileAuditWriter auditWriter;

    /** Time source for audit records. */
    private final Clock clock;

    /**
     * Creates the admin service with required collaborators and defaults for audit writer and clock.
     *
     * @param profileCatalog read catalog port
     * @param profileWriter writer port
     * @param repository grading job repository
     */
    public GradingProfileAdminService(final GradingProfileCatalog profileCatalog,
                                     final GradingProfileWriter profileWriter,
                                     final GradingJobRepository repository) {
        this(profileCatalog, profileWriter, repository, entry -> { }, Clock.systemUTC());
    }

    /**
     * Creates the admin service with all required collaborators.
     *
     * @param profileCatalog read catalog port
     * @param profileWriter writer port
     * @param repository grading job repository
     * @param profileAuditWriter writer port for persistent audit logs
     * @param newClock time source for audit events
     */
    @Autowired
    public GradingProfileAdminService(final GradingProfileCatalog profileCatalog,
                                     final GradingProfileWriter profileWriter,
                                     final GradingJobRepository repository,
                                     final ProfileAuditWriter profileAuditWriter,
                                     final Clock newClock) {
        this.catalog = Objects.requireNonNull(profileCatalog, "profileCatalog");
        this.writer = Objects.requireNonNull(profileWriter, "profileWriter");
        this.jobRepository = Objects.requireNonNull(repository, "repository");
        this.auditWriter = Objects.requireNonNull(profileAuditWriter, "profileAuditWriter");
        this.clock = Objects.requireNonNull(newClock, "clock");
    }

    /**
     * Lists all profiles ordered by id, including inactive ones.
     *
     * @return all profiles in the catalog
     */
    @Transactional(readOnly = true)
    public List<GradingProfile> findAll() {
        return catalog.findAll();
    }

    /**
     * Retrieves a profile by id, regardless of active status.
     *
     * @param id profile identifier
     * @return the profile if found
     * @throws ApiException if profile does not exist (404)
     */
    @Transactional(readOnly = true)
    public GradingProfile getById(final String id) {
        return catalog.find(id)
                .orElseThrow(() -> new ApiException(
                        HttpStatus.NOT_FOUND,
                        ErrorCode.SANDBOX_PROFILE_NOT_FOUND,
                        "Profile not found: " + id,
                        null,
                        Map.of(PROFILE_ID_PARAM, id)));
    }

    /**
     * Registers a new grading profile.
     *
     * @param profile the profile to create
     * @return the created profile
     * @throws ApiException if profile with same id already exists (409)
     */
    public GradingProfile create(final GradingProfile profile) {
        if (catalog.find(profile.id()).isPresent()) {
            throw new ApiException(
                    HttpStatus.CONFLICT,
                    ErrorCode.SANDBOX_PROFILE_ALREADY_EXISTS,
                    "Profile already exists: " + profile.id(),
                    null,
                    Map.of(PROFILE_ID_PARAM, profile.id()));
        }
        try {
            final GradingProfile saved = writer.insert(profile);
            auditWriter.record(new ProfileAuditEntry(
                    saved.id(),
                    "CREATE",
                    currentAdmin(),
                    null,
                    ProfileAuditSnapshot.from(saved),
                    clock.instant()
            ));
            logAudit(profile.id(), "create", List.of("all"));
            return saved;
        } catch (final DataIntegrityViolationException e) {
            final ApiException conflict = new ApiException(
                    HttpStatus.CONFLICT,
                    ErrorCode.SANDBOX_PROFILE_ALREADY_EXISTS,
                    "Profile already exists: " + profile.id(),
                    null,
                    Map.of(PROFILE_ID_PARAM, profile.id()));
            conflict.initCause(e);
            throw conflict;
        }
    }

    /**
     * Updates an existing profile, preserving its id and active status.
     *
     * @param id profile identifier
     * @param update updated profile attributes
     * @return the persisted updated profile
     * @throws ApiException if profile not found (404) or in-flight jobs conflict with lowered limits (409)
     */
    public GradingProfile update(final String id, final GradingProfile update) {
        return updateFromStored(id, stored -> update);
    }

    /**
     * Updates an existing profile with attributes built from the stored profile, which is read once: the fallback of
     * the attributes the request omits and the lowering check see the same snapshot.
     *
     * @param id profile identifier
     * @param toUpdate builds the updated profile attributes from the stored profile
     * @return the persisted updated profile
     * @throws ApiException if profile not found (404) or in-flight jobs conflict with lowered limits (409)
     */
    public GradingProfile updateFromStored(final String id, final Function<GradingProfile, GradingProfile> toUpdate) {
        final GradingProfile existing = getById(id);
        final GradingProfile update = toUpdate.apply(existing);

        if (isLoweringLimits(existing, update) && hasInFlightJobs(id)) {
            throw new ApiException(
                    HttpStatus.CONFLICT,
                    ErrorCode.SANDBOX_PROFILE_IN_USE,
                    "Profile " + id + " has in-flight grading jobs and its maximum limits cannot be lowered",
                    null,
                    Map.of(PROFILE_ID_PARAM, id));
        }

        final GradingProfile target = new GradingProfile(
                existing.id(),
                update.displayName(),
                existing.active(),
                update.image(),
                update.desktopToolchainImage(),
                existing.desktopAlignmentNote(),
                update.cpus(),
                update.pids(),
                update.minTimeoutSec(),
                update.minMemoryMb(),
                update.defaultTimeoutSec(),
                update.defaultMemoryMb(),
                update.maxTimeoutSec(),
                update.maxMemoryMb(),
                update.timeoutOptionsSec(),
                update.memoryOptionsMb(),
                update.cardTypes(),
                toolVersionAfterUpdate(existing, update)
        );

        final List<String> changedFields = detectChanges(existing, target);
        final GradingProfile saved = writer.save(target);
        auditWriter.record(new ProfileAuditEntry(
                id,
                "UPDATE",
                currentAdmin(),
                ProfileAuditSnapshot.from(existing),
                ProfileAuditSnapshot.from(saved),
                clock.instant()
        ));
        logAudit(id, "update", changedFields);
        return saved;
    }

    /**
     * Activates a profile idempotently.
     *
     * @param id profile identifier
     * @return the active profile
     * @throws ApiException if profile not found (404)
     */
    public GradingProfile activate(final String id) {
        final GradingProfile existing = getById(id);
        if (existing.active()) {
            return existing;
        }
        final GradingProfile target = new GradingProfile(
                existing.id(),
                existing.displayName(),
                true,
                existing.image(),
                existing.desktopToolchainImage(),
                existing.desktopAlignmentNote(),
                existing.cpus(),
                existing.pids(),
                existing.minTimeoutSec(),
                existing.minMemoryMb(),
                existing.defaultTimeoutSec(),
                existing.defaultMemoryMb(),
                existing.maxTimeoutSec(),
                existing.maxMemoryMb(),
                existing.timeoutOptionsSec(),
                existing.memoryOptionsMb(),
                existing.cardTypes(),
                existing.toolVersion()
        );
        final GradingProfile saved = writer.save(target);
        auditWriter.record(new ProfileAuditEntry(
                id,
                "ACTIVATE",
                currentAdmin(),
                ProfileAuditSnapshot.from(existing),
                ProfileAuditSnapshot.from(saved),
                clock.instant()
        ));
        logAudit(id, "activate", List.of("active"));
        return saved;
    }

    /**
     * Deactivates a profile idempotently when no jobs are currently running.
     *
     * @param id profile identifier
     * @return the inactive profile
     * @throws ApiException if profile not found (404) or jobs are in flight (409)
     */
    public GradingProfile deactivate(final String id) {
        final GradingProfile existing = getById(id);
        if (!existing.active()) {
            return existing;
        }
        if (hasInFlightJobs(id)) {
            throw new ApiException(
                    HttpStatus.CONFLICT,
                    ErrorCode.SANDBOX_PROFILE_IN_USE,
                    "Profile " + id + " has in-flight grading jobs and cannot be deactivated",
                    null,
                    Map.of(PROFILE_ID_PARAM, id));
        }
        final GradingProfile target = new GradingProfile(
                existing.id(),
                existing.displayName(),
                false,
                existing.image(),
                existing.desktopToolchainImage(),
                existing.desktopAlignmentNote(),
                existing.cpus(),
                existing.pids(),
                existing.minTimeoutSec(),
                existing.minMemoryMb(),
                existing.defaultTimeoutSec(),
                existing.defaultMemoryMb(),
                existing.maxTimeoutSec(),
                existing.maxMemoryMb(),
                existing.timeoutOptionsSec(),
                existing.memoryOptionsMb(),
                existing.cardTypes(),
                existing.toolVersion()
        );
        final GradingProfile saved = writer.save(target);
        auditWriter.record(new ProfileAuditEntry(
                id,
                "DEACTIVATE",
                currentAdmin(),
                ProfileAuditSnapshot.from(existing),
                ProfileAuditSnapshot.from(saved),
                clock.instant()
        ));
        logAudit(id, "deactivate", List.of("active"));
        return saved;
    }

    // An explicit version always wins. Without one, the stored version is kept only while the image is the
    // same: a new image must never keep describing itself with the version of the old one (HU-12.3-T2).
    private static String toolVersionAfterUpdate(final GradingProfile existing, final GradingProfile update) {
        if (update.toolVersion() != null) {
            return update.toolVersion();
        }
        return Objects.equals(existing.image(), update.image()) ? existing.toolVersion() : null;
    }

    private boolean isLoweringLimits(final GradingProfile existing, final GradingProfile update) {
        return update.maxTimeoutSec() < existing.maxTimeoutSec()
                || update.maxMemoryMb() < existing.maxMemoryMb();
    }

    private boolean hasInFlightJobs(final String profileId) {
        return jobRepository.countByProfileIdAndStateIn(profileId, IN_FLIGHT_STATES) > 0;
    }

    private List<String> detectChanges(final GradingProfile oldProfile, final GradingProfile newProfile) {
        final List<String> changes = new ArrayList<>();
        if (!Objects.equals(oldProfile.displayName(), newProfile.displayName())) {
            changes.add("displayName");
        }
        if (!Objects.equals(oldProfile.image(), newProfile.image())) {
            changes.add("image");
        }
        if (!Objects.equals(oldProfile.desktopToolchainImage(), newProfile.desktopToolchainImage())) {
            changes.add("desktopToolchainImage");
        }
        if (!Objects.equals(oldProfile.toolVersion(), newProfile.toolVersion())) {
            changes.add("toolVersion");
        }
        if (!Objects.equals(oldProfile.desktopAlignmentNote(), newProfile.desktopAlignmentNote())) {
            changes.add("desktopAlignmentNote");
        }
        if (!Objects.equals(oldProfile.cpus(), newProfile.cpus())) {
            changes.add("cpus");
        }
        addLimitChanges(changes, oldProfile, newProfile);
        if (!Objects.equals(oldProfile.timeoutOptionsSec(), newProfile.timeoutOptionsSec())) {
            changes.add("timeoutOptionsSec");
        }
        if (!Objects.equals(oldProfile.memoryOptionsMb(), newProfile.memoryOptionsMb())) {
            changes.add("memoryOptionsMb");
        }
        if (!Objects.equals(oldProfile.cardTypes(), newProfile.cardTypes())) {
            changes.add("cardTypes");
        }
        return changes;
    }

    private static void addLimitChanges(final List<String> changes, final GradingProfile oldProfile,
                                        final GradingProfile newProfile) {
        addIfChanged(changes, "pids", oldProfile.pids(), newProfile.pids());
        addIfChanged(changes, "minTimeoutSec", oldProfile.minTimeoutSec(), newProfile.minTimeoutSec());
        addIfChanged(changes, "minMemoryMb", oldProfile.minMemoryMb(), newProfile.minMemoryMb());
        addIfChanged(changes, "defaultTimeoutSec", oldProfile.defaultTimeoutSec(), newProfile.defaultTimeoutSec());
        addIfChanged(changes, "defaultMemoryMb", oldProfile.defaultMemoryMb(), newProfile.defaultMemoryMb());
        addIfChanged(changes, "maxTimeoutSec", oldProfile.maxTimeoutSec(), newProfile.maxTimeoutSec());
        addIfChanged(changes, "maxMemoryMb", oldProfile.maxMemoryMb(), newProfile.maxMemoryMb());
    }

    private static void addIfChanged(final List<String> changes, final String field, final int before,
                                     final int after) {
        if (before != after) {
            changes.add(field);
        }
    }

    private String currentAdmin() {
        final Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        return authentication != null && authentication.getName() != null
                ? authentication.getName()
                : "anonymous";
    }

    private void logAudit(final String id, final String action, final List<String> fields) {
        LOGGER.info("Admin {} performed {} on profile {}: changed fields [{}]",
                currentAdmin(), action, id, String.join(", ", fields));
    }
}
