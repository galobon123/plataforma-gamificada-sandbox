package ar.edu.utn.frc.tup.p4.security.agent.jobtoken;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.slf4j.LoggerFactory;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Duration;
import java.util.List;
import java.util.UUID;

import static ar.edu.utn.frc.tup.p4.security.agent.jobtoken.JobTokenTestSupport.NOW;
import static ar.edu.utn.frc.tup.p4.security.agent.jobtoken.JobTokenTestSupport.fixedClock;
import static ar.edu.utn.frc.tup.p4.security.agent.jobtoken.JobTokenTestSupport.properties;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class JobTokenIssuerTest {

    private final JobTokenStore store = mock(JobTokenStore.class);
    private final PlatformTransactionManager txManager = mock(PlatformTransactionManager.class);
    private final JobTokenCodec codec = new JobTokenCodec(properties(), new ObjectMapper(), fixedClock());
    private final JobTokenIssuer issuer = new JobTokenIssuer(codec, store, new TransactionTemplate(txManager),
            properties(), fixedClock());

    @Test
    void issuesATokenWithTheExpectedClaims() {
        final IssuedJobToken issued = issuer.issue(7L);

        final JobTokenClaims claims = codec.verify(issued.value());
        assertThat(claims.jobId()).isEqualTo(7L);
        assertThat(claims.issuedAt()).isEqualTo(NOW);
        assertThat(claims.expiresAt()).isEqualTo(NOW.plus(Duration.ofMinutes(15)));
        assertThat(issued.tokenId()).isEqualTo(claims.jti().toString());
        assertThat(issued.expiresAt()).isEqualTo(claims.expiresAt());
    }

    @Test
    void aRunBudgetGetsATokenForTheBudgetPlusTheQueueMargin() {
        final IssuedJobToken issued = issuer.issueForRun(7L, Duration.ofMinutes(20));

        final JobTokenClaims claims = codec.verify(issued.value());
        assertThat(claims.issuedAt()).isEqualTo(NOW);
        assertThat(claims.expiresAt()).isEqualTo(NOW.plus(Duration.ofMinutes(30)));
        assertThat(issued.expiresAt()).isEqualTo(claims.expiresAt());
    }

    @Test
    void aRunBudgetTokenIsCappedAtTheMaximumTtl() {
        final IssuedJobToken issued = issuer.issueForRun(7L, Duration.ofMinutes(50));

        assertThat(issued.expiresAt()).isEqualTo(NOW.plus(Duration.ofHours(1)));
    }

    @Test
    void clampingARunBudgetTokenAtTheMaximumTtlWarnsWithoutLoggingTheToken() {
        final ListAppender<ILoggingEvent> appender = captureLog();
        try {
            final IssuedJobToken issued = issuer.issueForRun(7L, Duration.ofMinutes(55));

            assertThat(appender.list).hasSize(1);
            final ILoggingEvent event = appender.list.get(0);
            assertThat(event.getLevel()).isEqualTo(Level.WARN);
            assertThat(event.getFormattedMessage()).contains("7", "PT1H5M", "PT1H")
                    .doesNotContain(issued.value());
        } finally {
            releaseLog(appender);
        }
    }

    @Test
    void aRunBudgetTokenThatIsNotClampedLogsNothing() {
        final ListAppender<ILoggingEvent> appender = captureLog();
        try {
            issuer.issueForRun(7L, Duration.ofMinutes(20));
            issuer.issueForRun(7L, Duration.ofMinutes(1));

            assertThat(appender.list).isEmpty();
        } finally {
            releaseLog(appender);
        }
    }

    private static ListAppender<ILoggingEvent> captureLog() {
        final ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        ((Logger) LoggerFactory.getLogger(JobTokenIssuer.class)).addAppender(appender);
        return appender;
    }

    private static void releaseLog(final ListAppender<ILoggingEvent> appender) {
        ((Logger) LoggerFactory.getLogger(JobTokenIssuer.class)).detachAppender(appender);
    }

    @Test
    void aRunBudgetTokenIsNeverShorterThanTheConfiguredTtl() {
        final IssuedJobToken issued = issuer.issueForRun(7L, Duration.ofMinutes(1));

        assertThat(issued.expiresAt()).isEqualTo(NOW.plus(Duration.ofMinutes(15)));
    }

    @Test
    void aRunBudgetTokenIsRegisteredWithItsOwnExpiry() {
        final IssuedJobToken issued = issuer.issueForRun(7L, Duration.ofMinutes(20));

        final ArgumentCaptor<StoredJobToken> row = ArgumentCaptor.forClass(StoredJobToken.class);
        verify(store).insert(row.capture());
        assertThat(row.getValue().expiresAt()).isEqualTo(issued.expiresAt());
        verify(store).revokeUnusedFor(7L, NOW);
    }

    @Test
    void rejectsARunBudgetOfANonPositiveJobId() {
        assertThatThrownBy(() -> issuer.issueForRun(0L, Duration.ofMinutes(1)))
                .isInstanceOf(IllegalArgumentException.class);
        verifyNoInteractions(store);
    }

    @Test
    void usesADifferentJtiOnEveryIssue() {
        assertThat(issuer.issue(7L).tokenId()).isNotEqualTo(issuer.issue(7L).tokenId());
    }

    @Test
    void revokesTheUnusedTokensBeforeRegisteringTheNewOne() {
        final IssuedJobToken issued = issuer.issue(7L);

        final InOrder order = inOrder(store);
        order.verify(store).revokeUnusedFor(7L, NOW);
        final ArgumentCaptor<StoredJobToken> row = ArgumentCaptor.forClass(StoredJobToken.class);
        order.verify(store).insert(row.capture());
        assertThat(row.getValue().jti().toString()).isEqualTo(issued.tokenId());
        assertThat(row.getValue().jobId()).isEqualTo(7L);
        assertThat(row.getValue().issuedAt()).isEqualTo(NOW);
        assertThat(row.getValue().expiresAt()).isEqualTo(issued.expiresAt());
        assertThat(row.getValue().usedAt()).isNull();
        assertThat(row.getValue().revokedAt()).isNull();
    }

    @Test
    void aSigningFailureLeavesNoRowBehind() {
        final JobTokenCodec failing = mock(JobTokenCodec.class);
        when(failing.sign(any())).thenThrow(new IllegalStateException("key unavailable"));
        final JobTokenIssuer broken = new JobTokenIssuer(failing, store, new TransactionTemplate(txManager),
                properties(), fixedClock());

        assertThatThrownBy(() -> broken.issue(7L)).isInstanceOf(IllegalStateException.class);

        verifyNoInteractions(store);
    }

    @Test
    void runsInsideOneTransaction() {
        issuer.issue(7L);

        verify(txManager).getTransaction(any());
    }

    @Test
    void toStringDoesNotShowTheJwt() {
        final IssuedJobToken issued = issuer.issue(7L);

        assertThat(issued.toString()).doesNotContain(issued.value()).contains(issued.tokenId());
    }

    @Test
    void rejectsANonPositiveJobIdWithoutTouchingTheStore() {
        assertThatThrownBy(() -> issuer.issue(0L)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> issuer.issue(-1L)).isInstanceOf(IllegalArgumentException.class);
        verifyNoInteractions(store);
    }

    @Test
    void revokeRevokesTheUsedTokensToo() {
        issuer.revoke(7L);

        verify(store).revokeAllFor(7L, NOW);
    }

    @Test
    void activeTokenIdsListsTheTokensTheStoreStillHoldsLiveForTheJob() {
        final UUID live = UUID.randomUUID();
        when(store.findLiveIdsFor(7L)).thenReturn(List.of(live));

        assertThat(issuer.activeTokenIds(7L)).containsExactly(live);
    }

    @Test
    void revokeByIdRevokesOnlyThoseTokens() {
        final UUID old = UUID.randomUUID();

        issuer.revoke(List.of(old));

        verify(store).revokeByIds(List.of(old), NOW);
        verify(store, never()).revokeAllFor(anyLong(), any());
    }
}
