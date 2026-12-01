package ar.edu.utn.frc.tup.p4.grading.adapter;

import ar.edu.utn.frc.tup.p4.grading.GradingProfileFixtures;
import ar.edu.utn.frc.tup.p4.grading.adapter.persistence.GradingJobRepository;
import ar.edu.utn.frc.tup.p4.grading.domain.port.GradingProfileCatalog;
import ar.edu.utn.frc.tup.p4.grading.domain.port.GradingProfileWriter;
import ar.edu.utn.frc.tup.p4.grading.domain.port.ProfileAuditWriter;
import ar.edu.utn.frc.tup.p4.grading.domain.profile.CardSelector;
import ar.edu.utn.frc.tup.p4.grading.domain.profile.CardType;
import ar.edu.utn.frc.tup.p4.grading.domain.profile.GradingProfile;
import ar.edu.utn.frc.tup.p4.shared.errors.ApiException;
import ar.edu.utn.frc.tup.p4.shared.errors.ErrorCode;
import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Unit tests for {@link GradingProfileAdminService}.
 */
class GradingProfileAdminServiceTest {

    private static final String ID = "test-profile";
    private static final String ADMIN_USER = "admin-tester";
    private static final String IMAGE =
            "ghcr.io/test/runner@sha256:1111111111111111111111111111111111111111111111111111111111111111";
    private static final String OTHER_IMAGE =
            "ghcr.io/test/runner@sha256:2222222222222222222222222222222222222222222222222222222222222222";

    private final GradingProfileCatalog catalog = mock(GradingProfileCatalog.class);
    private final GradingProfileWriter writer = mock(GradingProfileWriter.class);
    private final GradingJobRepository jobRepository = mock(GradingJobRepository.class);
    private final ProfileAuditWriter auditWriter = mock(ProfileAuditWriter.class);
    private final Instant now = Instant.parse("2026-10-20T12:00:00Z");
    private final Clock clock = Clock.fixed(now, ZoneOffset.UTC);
    private final GradingProfileAdminService service =
            new GradingProfileAdminService(catalog, writer, jobRepository, auditWriter, clock);

    private ListAppender<ILoggingEvent> appender;
    private Logger logger;
    private Level previousLevel;

    @BeforeEach
    void setUp() {
        SecurityContextHolder.getContext().setAuthentication(
                new TestingAuthenticationToken(ADMIN_USER, "password", "ROLE_ADMIN"));
        logger = (Logger) LoggerFactory.getLogger(GradingProfileAdminService.class);
        previousLevel = logger.getLevel();
        logger.setLevel(Level.INFO);
        appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
        if (logger != null && appender != null) {
            logger.detachAppender(appender);
            logger.setLevel(previousLevel);
        }
    }

    @Test
    @DisplayName("create throws 409 PROFILE_ALREADY_EXISTS when id already exists in catalog")
    void createThrowsConflictWhenProfileAlreadyExists() {
        final GradingProfile profile = aProfile(ID, 60, 512, false);
        when(catalog.find(ID)).thenReturn(Optional.of(profile));

        final ApiException ex = assertThrows(ApiException.class, () -> service.create(profile));
        assertEquals(HttpStatus.CONFLICT, ex.getStatus());
        assertEquals(ErrorCode.SANDBOX_PROFILE_ALREADY_EXISTS, ex.getCode());
        verify(writer, never()).insert(any());
    }

    @Test
    @DisplayName("create catches DataIntegrityViolationException and throws 409 PROFILE_ALREADY_EXISTS")
    void createThrowsConflictOnDataIntegrityViolation() {
        final GradingProfile profile = aProfile(ID, 60, 512, false);
        when(catalog.find(ID)).thenReturn(Optional.empty());
        when(writer.insert(profile)).thenThrow(new DataIntegrityViolationException("duplicate key"));

        final ApiException ex = assertThrows(ApiException.class, () -> service.create(profile));
        assertEquals(HttpStatus.CONFLICT, ex.getStatus());
        assertEquals(ErrorCode.SANDBOX_PROFILE_ALREADY_EXISTS, ex.getCode());
        assertThat(ex.getParams()).containsEntry("profileId", ID);
        assertThat(ex.getCause()).isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    @DisplayName("create persists profile and logs audit line naming the administrator")
    void createPersistsProfileAndLogsAudit() {
        final GradingProfile profile = aProfile(ID, 60, 512, false);
        when(catalog.find(ID)).thenReturn(Optional.empty());
        when(writer.insert(profile)).thenReturn(profile);

        final GradingProfile created = service.create(profile);
        assertThat(created).isEqualTo(profile);
        verify(writer).insert(profile);
        verify(auditWriter).record(argThat(entry -> entry.action().equals("CREATE")
                && entry.author().equals(ADMIN_USER)
                && entry.beforeState() == null
                && entry.afterState().id().equals(ID)));

        assertThat(appender.list).anySatisfy(event -> {
            assertThat(event.getLevel()).isEqualTo(Level.INFO);
            assertThat(event.getFormattedMessage())
                    .contains(ADMIN_USER)
                    .contains("create")
                    .contains(ID);
        });
    }

    @Test
    @DisplayName("findById throws 404 PROFILE_NOT_FOUND when profile is missing")
    void findByIdThrowsNotFoundWhenMissing() {
        when(catalog.find(ID)).thenReturn(Optional.empty());

        final ApiException ex = assertThrows(ApiException.class, () -> service.getById(ID));
        assertEquals(HttpStatus.NOT_FOUND, ex.getStatus());
        assertEquals(ErrorCode.SANDBOX_PROFILE_NOT_FOUND, ex.getCode());
    }

    @Test
    @DisplayName("findById returns profile when found")
    void findByIdReturnsProfileWhenFound() {
        final GradingProfile profile = aProfile(ID, 60, 512, true);
        when(catalog.find(ID)).thenReturn(Optional.of(profile));

        assertThat(service.getById(ID)).isEqualTo(profile);
    }

    @Test
    @DisplayName("findAll returns all profiles ordered by id")
    void findAllReturnsProfiles() {
        final List<GradingProfile> profiles = List.of(aProfile("a", 60, 512, true), aProfile("b", 60, 512, false));
        when(catalog.findAll()).thenReturn(profiles);

        assertThat(service.findAll()).isEqualTo(profiles);
    }

    @Test
    @DisplayName("update throws 409 PROFILE_IN_USE when lowering max_timeout_sec with active jobs")
    void updateThrowsConflictWhenLoweringMaxTimeoutWithInFlightJobs() {
        final GradingProfile existing = aProfile(ID, 120, 1024, true);
        final GradingProfile update = aProfile(ID, 60, 1024, true);
        when(catalog.find(ID)).thenReturn(Optional.of(existing));
        when(jobRepository.countByProfileIdAndStateIn(ID, List.of("DISPATCHED", "RUNNING"))).thenReturn(1L);

        final ApiException ex = assertThrows(ApiException.class, () -> service.update(ID, update));
        assertEquals(HttpStatus.CONFLICT, ex.getStatus());
        assertEquals(ErrorCode.SANDBOX_PROFILE_IN_USE, ex.getCode());
        verify(writer, never()).save(any());
    }

    @Test
    @DisplayName("update throws 409 PROFILE_IN_USE when lowering max_memory_mb with active jobs")
    void updateThrowsConflictWhenLoweringMaxMemoryWithInFlightJobs() {
        final GradingProfile existing = aProfile(ID, 120, 1024, true);
        final GradingProfile update = aProfile(ID, 120, 512, true);
        when(catalog.find(ID)).thenReturn(Optional.of(existing));
        when(jobRepository.countByProfileIdAndStateIn(ID, List.of("DISPATCHED", "RUNNING"))).thenReturn(2L);

        final ApiException ex = assertThrows(ApiException.class, () -> service.update(ID, update));
        assertEquals(HttpStatus.CONFLICT, ex.getStatus());
        assertEquals(ErrorCode.SANDBOX_PROFILE_IN_USE, ex.getCode());
        verify(writer, never()).save(any());
    }

    @Test
    @DisplayName("update succeeds when lowering limits if only PENDING or COMPLETED jobs exist")
    void updateSucceedsWhenLoweringLimitsWithoutInFlightJobs() {
        final GradingProfile existing = aProfile(ID, 120, 1024, true);
        final GradingProfile update = aProfile(ID, 60, 512, true);
        when(catalog.find(ID)).thenReturn(Optional.of(existing));
        when(jobRepository.countByProfileIdAndStateIn(ID, List.of("DISPATCHED", "RUNNING"))).thenReturn(0L);
        when(writer.save(any())).thenAnswer(inv -> inv.getArgument(0));

        assertDoesNotThrow(() -> service.update(ID, update));
        verify(writer).save(argThat(p -> p.maxTimeoutSec() == 60 && p.maxMemoryMb() == 512));
    }

    @Test
    @DisplayName("update succeeds when raising limits even if jobs are RUNNING")
    void updateSucceedsWhenRaisingLimitsWithRunningJobs() {
        final GradingProfile existing = aProfile(ID, 60, 512, true);
        final GradingProfile update = aProfile(ID, 120, 1024, true);
        when(catalog.find(ID)).thenReturn(Optional.of(existing));
        when(writer.save(any())).thenAnswer(inv -> inv.getArgument(0));

        assertDoesNotThrow(() -> service.update(ID, update));
        verify(jobRepository, never()).countByProfileIdAndStateIn(any(), any());
        verify(writer).save(argThat(p -> p.maxTimeoutSec() == 120 && p.maxMemoryMb() == 1024));
    }

    @Test
    @DisplayName("update succeeds when changing image even if jobs are RUNNING")
    void updateSucceedsWhenChangingImageWithRunningJobs() {
        final GradingProfile existing = aProfile(ID, 60, 512, true);
        final GradingProfile update = GradingProfileFixtures.withoutMinimums(
                ID, "Renamed", true, OTHER_IMAGE, null, null, new BigDecimal("1.50"), 128,
                30, 256, 60, 512, List.of(30, 60), List.of(256, 512), existing.cardTypes(), null);
        when(catalog.find(ID)).thenReturn(Optional.of(existing));
        when(writer.save(any())).thenAnswer(inv -> inv.getArgument(0));

        assertDoesNotThrow(() -> service.update(ID, update));
        verify(jobRepository, never()).countByProfileIdAndStateIn(any(), any());
        verify(writer).save(argThat(p -> OTHER_IMAGE.equals(p.image())));
    }

    @Test
    @DisplayName("update keeps the stored desktop alignment note, which the request cannot carry")
    void updateKeepsTheDesktopAlignmentNote() {
        final GradingProfile base = aProfile(ID, 60, 512, false);
        final GradingProfile existing = GradingProfileFixtures.withoutMinimums(
                ID, base.displayName(), false, IMAGE, null, "stored note", base.cpus(), base.pids(),
                30, 256, 60, 512, List.of(30, 60), List.of(256, 512), base.cardTypes(), null);
        final GradingProfile update = GradingProfileFixtures.withoutMinimums(
                ID, "Renamed", false, IMAGE, null, null, base.cpus(), base.pids(),
                30, 256, 60, 512, List.of(30, 60), List.of(256, 512), base.cardTypes(), null);
        when(catalog.find(ID)).thenReturn(Optional.of(existing));
        when(writer.save(any())).thenAnswer(inv -> inv.getArgument(0));

        final GradingProfile updated = service.update(ID, update);

        assertThat(updated.desktopAlignmentNote()).isEqualTo("stored note");
    }

    @Test
    @DisplayName("updateFromStored builds the update from the stored profile and reads it once")
    void updateFromStoredReadsTheProfileOnce() {
        final GradingProfile existing = aProfile(ID, 60, 512, false);
        when(catalog.find(ID)).thenReturn(Optional.of(existing));
        when(writer.save(any())).thenAnswer(inv -> inv.getArgument(0));

        final GradingProfile updated = service.updateFromStored(ID, stored -> new GradingProfile(
                ID, "Renamed", false, IMAGE, null, null, stored.cpus(), stored.pids(),
                stored.minTimeoutSec(), stored.minMemoryMb(), 60, 512, 60, 512,
                stored.timeoutOptionsSec(), stored.memoryOptionsMb(), stored.cardTypes(), null));

        assertThat(updated.displayName()).isEqualTo("Renamed");
        verify(catalog, times(1)).find(ID);
    }

    @Test
    @DisplayName("update preserves id and active status and logs changed fields")
    void updatePreservesIdAndActiveAndLogsAudit() {
        final GradingProfile existing = aProfile(ID, 60, 512, false);
        final GradingProfile updateAttempt = GradingProfileFixtures.withoutMinimums(
                "tampered-id", "New Display Name", true, IMAGE, null, null, new BigDecimal("2.00"), 256,
                30, 256, 60, 512, List.of(30, 60), List.of(256, 512), existing.cardTypes(), null);
        when(catalog.find(ID)).thenReturn(Optional.of(existing));
        when(writer.save(any())).thenAnswer(inv -> inv.getArgument(0));

        final GradingProfile updated = service.update(ID, updateAttempt);
        assertThat(updated.id()).isEqualTo(ID);
        assertThat(updated.active()).isFalse();
        assertThat(updated.displayName()).isEqualTo("New Display Name");
        verify(auditWriter).record(argThat(entry -> entry.action().equals("UPDATE")
                && entry.author().equals(ADMIN_USER)
                && entry.beforeState().displayName().equals("Profile " + ID)
                && entry.afterState().displayName().equals("New Display Name")));

        assertThat(appender.list).anySatisfy(event -> {
            assertThat(event.getLevel()).isEqualTo(Level.INFO);
            assertThat(event.getFormattedMessage())
                    .contains(ADMIN_USER)
                    .contains("update")
                    .contains("displayName")
                    .contains("cpus")
                    .contains("pids");
        });
    }

    @Test
    @DisplayName("activate marks profile active, saves it and logs audit")
    void activateMarksProfileActive() {
        final GradingProfile inactive = aProfile(ID, 60, 512, false);
        when(catalog.find(ID)).thenReturn(Optional.of(inactive));
        when(writer.save(any())).thenAnswer(inv -> inv.getArgument(0));

        final GradingProfile activated = service.activate(ID);
        assertThat(activated.active()).isTrue();
        verify(writer).save(argThat(GradingProfile::active));
        verify(auditWriter).record(argThat(entry -> entry.action().equals("ACTIVATE")
                && entry.author().equals(ADMIN_USER)
                && !entry.beforeState().active()
                && entry.afterState().active()));

        assertThat(appender.list).anySatisfy(event -> {
            assertThat(event.getLevel()).isEqualTo(Level.INFO);
            assertThat(event.getFormattedMessage())
                    .contains(ADMIN_USER)
                    .contains("activate")
                    .contains("active");
        });
    }

    @Test
    @DisplayName("activate is idempotent when profile is already active")
    void activateIsIdempotent() {
        final GradingProfile active = aProfile(ID, 60, 512, true);
        when(catalog.find(ID)).thenReturn(Optional.of(active));

        final GradingProfile result = service.activate(ID);
        assertThat(result.active()).isTrue();
        verify(writer, never()).save(any());
        verify(auditWriter, never()).record(any());
    }

    @Test
    @DisplayName("deactivate throws 409 PROFILE_IN_USE when running jobs exist")
    void deactivateThrowsConflictWhenRunningJobsExist() {
        final GradingProfile active = aProfile(ID, 60, 512, true);
        when(catalog.find(ID)).thenReturn(Optional.of(active));
        when(jobRepository.countByProfileIdAndStateIn(ID, List.of("DISPATCHED", "RUNNING"))).thenReturn(3L);

        final ApiException ex = assertThrows(ApiException.class, () -> service.deactivate(ID));
        assertEquals(HttpStatus.CONFLICT, ex.getStatus());
        assertEquals(ErrorCode.SANDBOX_PROFILE_IN_USE, ex.getCode());
        verify(writer, never()).save(any());
        verify(auditWriter, never()).record(any());
    }

    @Test
    @DisplayName("deactivate marks profile inactive when no active jobs exist")
    void deactivateMarksProfileInactive() {
        final GradingProfile active = aProfile(ID, 60, 512, true);
        when(catalog.find(ID)).thenReturn(Optional.of(active));
        when(jobRepository.countByProfileIdAndStateIn(ID, List.of("DISPATCHED", "RUNNING"))).thenReturn(0L);
        when(writer.save(any())).thenAnswer(inv -> inv.getArgument(0));

        final GradingProfile deactivated = service.deactivate(ID);
        assertThat(deactivated.active()).isFalse();
        verify(writer).save(argThat(p -> !p.active()));
        verify(auditWriter).record(argThat(entry -> entry.action().equals("DEACTIVATE")
                && entry.author().equals(ADMIN_USER)
                && entry.beforeState().active()
                && !entry.afterState().active()));

        assertThat(appender.list).anySatisfy(event -> {
            assertThat(event.getLevel()).isEqualTo(Level.INFO);
            assertThat(event.getFormattedMessage())
                    .contains(ADMIN_USER)
                    .contains("deactivate")
                    .contains("active");
        });
    }

    @Test
    @DisplayName("deactivate is idempotent when profile is already inactive")
    void deactivateIsIdempotent() {
        final GradingProfile inactive = aProfile(ID, 60, 512, false);
        when(catalog.find(ID)).thenReturn(Optional.of(inactive));

        final GradingProfile result = service.deactivate(ID);
        assertThat(result.active()).isFalse();
        verify(writer, never()).save(any());
        verify(auditWriter, never()).record(any());
    }

    private GradingProfile withImageAndVersion(final String image, final String version) {
        final GradingProfile base = aProfile(ID, 60, 512, true);
        return GradingProfileFixtures.withoutMinimums(ID, base.displayName(), true, image, null, null, base.cpus(), base.pids(),
                30, 256, 60, 512, List.of(30, 60), List.of(256, 512), base.cardTypes(), version);
    }

    @Test
    @DisplayName("update resets tool_version when the image changes and no version is sent")
    void updateResetsToolVersionWhenTheImageChangesWithoutAVersion() {
        when(catalog.find(ID)).thenReturn(Optional.of(withImageAndVersion(IMAGE, "1.2.2")));
        when(writer.save(any())).thenAnswer(inv -> inv.getArgument(0));

        final GradingProfile updated = service.update(ID, withImageAndVersion(OTHER_IMAGE, null));

        assertThat(updated.toolVersion()).isNull();
    }

    @Test
    @DisplayName("update keeps tool_version when the image is unchanged and no version is sent")
    void updateKeepsToolVersionWhenTheImageIsUnchanged() {
        when(catalog.find(ID)).thenReturn(Optional.of(withImageAndVersion(IMAGE, "1.2.2")));
        when(writer.save(any())).thenAnswer(inv -> inv.getArgument(0));

        final GradingProfile updated = service.update(ID, withImageAndVersion(IMAGE, null));

        assertThat(updated.toolVersion()).isEqualTo("1.2.2");
    }

    @Test
    @DisplayName("update stores an explicit tool_version even when the image changes")
    void updateStoresAnExplicitToolVersionWhenTheImageChanges() {
        when(catalog.find(ID)).thenReturn(Optional.of(withImageAndVersion(IMAGE, "1.2.2")));
        when(writer.save(any())).thenAnswer(inv -> inv.getArgument(0));

        final GradingProfile updated = service.update(ID, withImageAndVersion(OTHER_IMAGE, "2.0.0"));

        assertThat(updated.toolVersion()).isEqualTo("2.0.0");
    }

    @Test
    @DisplayName("an update of only tool_version shows the old and the new value in the audit")
    void auditShowsTheToolVersionChange() {
        when(catalog.find(ID)).thenReturn(Optional.of(withImageAndVersion(IMAGE, "1.2.2")));
        when(writer.save(any())).thenAnswer(inv -> inv.getArgument(0));

        service.update(ID, withImageAndVersion(IMAGE, "1.3.0"));

        verify(auditWriter).record(argThat(entry -> "1.2.2".equals(entry.beforeState().toolVersion())
                && "1.3.0".equals(entry.afterState().toolVersion())));
    }

    private static GradingProfile aProfile(final String id, final int maxTimeout, final int maxMemory, final boolean active) {
        return GradingProfileFixtures.withoutMinimums(
                id, "Profile " + id, active, IMAGE, null, null, new BigDecimal("1.50"), 128,
                30, 256, maxTimeout, maxMemory, List.of(30, maxTimeout), List.of(256, maxMemory),
                List.of(new CardType("class", "Class", List.of(
                        new CardSelector("classes", "Class", "java-binary-name", 1, 1)))), null
        );
    }
}
