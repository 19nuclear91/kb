package com.zhishiku.kb.app.service.impl.answercard;

import com.zhishiku.kb.app.config.AnswerCardImpactProperties;
import com.zhishiku.kb.app.domain.answercard.AnswerCard;
import com.zhishiku.kb.app.domain.dto.answercard.AnswerCardImpactWork;
import com.zhishiku.kb.app.mapper.answercard.AnswerCardImpactWorkMapper;
import com.zhishiku.kb.app.mapper.answercard.AnswerCardMapper;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.function.Consumer;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;

class AnswerCardImpactAnalysisTest {
    private final AnswerCardImpactWorkMapper works = mock(AnswerCardImpactWorkMapper.class);
    private final AnswerCardMapper cards = mock(AnswerCardMapper.class);
    private final AnswerCardImpactProperties properties = new AnswerCardImpactProperties();
    private final AnswerCardImpactTransaction transactions = new AnswerCardImpactTransaction(works, cards, properties);

    @Test
    void analysisBatchLocksCardsInOrderMergesAndAdvancesOnlyAfterAllCandidates() {
        properties.setCandidateBatchSize(2);
        var claim = claim(1, 0, 3, 0);
        when(works.lockClaim(1, 31, "impact-test", 3)).thenReturn(0L);
        when(works.event(31)).thenReturn(sourceEvent());
        when(works.candidates(31, 0, 2)).thenReturn(List.of(new AnswerCardImpactWork.Candidate(4, 8),
                new AnswerCardImpactWork.Candidate(9, 13)));
        when(cards.lockCard(4)).thenReturn(card(4));
        when(cards.lockCard(9)).thenReturn(new AnswerCard(9, 3, 1, 13L, null, sourceEvent().occurredAt()));
        when(works.merge(any())).thenReturn(1);
        when(works.advance(1, "impact-test", 3, 13, false, 60)).thenReturn(1);

        assertThat(transactions.batch(claim, "impact-test")).isFalse();

        InOrder order = inOrder(cards, works);
        order.verify(cards).lockCard(4);
        order.verify(works).initializeCard(4);
        order.verify(works).merge(any());
        order.verify(works).queueReview(4, 8);
        order.verify(cards).lockCard(9);
        order.verify(works).initializeCard(9);
        order.verify(works).merge(any());
        order.verify(works).queueReview(9, 13);
        order.verify(works).advance(1, "impact-test", 3, 13, false, 60);
    }

    @Test
    void repeatedRevisionOrDuplicateCardCannotAdvanceTheBatch() {
        var claim = claim(1, 7, 3, 0);
        when(works.lockClaim(1, 31, "impact-test", 3)).thenReturn(7L);
        when(works.event(31)).thenReturn(sourceEvent());
        when(works.candidates(31, 7, 50)).thenReturn(List.of(new AnswerCardImpactWork.Candidate(8, 7)))
                .thenReturn(List.of(new AnswerCardImpactWork.Candidate(8, 9), new AnswerCardImpactWork.Candidate(8, 10)));
        for (int attempt = 0; attempt < 2; attempt++) {
            assertThatThrownBy(() -> transactions.batch(claim, "impact-test")).isInstanceOf(IllegalStateException.class);
        }
        verify(cards, never()).lockCard(anyLong());
        verify(works, never()).merge(any());
    }

    @Test
    void staleClaimStopsBeforeReadingOrAdvancingWork() {
        var claim = claim(1, 0, 2, 1);
        when(works.lockClaim(1, 31, "impact-test", 2)).thenReturn(null);

        assertThatThrownBy(() -> transactions.batch(claim, "impact-test"))
                .isInstanceOf(AnswerCardImpactLeaseLost.class);

        verify(works, never()).event(31);
        verify(works, never()).advance(1, "impact-test", 2, 0, true, 60);
    }

    @Test
    void shortCandidatePageFinishesAndClearsTheLease() {
        properties.setCandidateBatchSize(2);
        var claim = claim(2, 0, 4, 0);
        when(works.lockClaim(2, 31, "impact-test", 4)).thenReturn(0L);
        when(works.event(31)).thenReturn(sourceEvent());
        when(works.candidates(31, 0, 2)).thenReturn(List.of(new AnswerCardImpactWork.Candidate(6, 8)));
        when(cards.lockCard(6)).thenReturn(card(6));
        when(works.merge(any())).thenReturn(0);
        when(works.advance(2, "impact-test", 4, 8, true, 60)).thenReturn(1);

        assertThat(transactions.batch(claim, "impact-test")).isTrue();

        verify(works).advance(2, "impact-test", 4, 8, true, 60);
        verify(works, never()).queueReview(anyLong(), anyLong());
    }

    @Test
    void emptyRealtimePageFinishesWithoutLockingOrCreatingAnImpactTask() {
        properties.setCandidateBatchSize(2);
        var claim = claim(9, 0, 7, 0);
        when(works.lockClaim(9, 31, "impact-test", 7)).thenReturn(0L);
        when(works.event(31)).thenReturn(sourceEvent());
        when(works.candidates(31, 0, 2)).thenReturn(List.of());
        when(works.advance(9, "impact-test", 7, 0, true, 60)).thenReturn(1);

        assertThat(transactions.batch(claim, "impact-test")).isTrue();

        verify(works).advance(9, "impact-test", 7, 0, true, 60);
        verify(cards, never()).lockCard(anyLong());
        verify(works, never()).initializeCard(anyLong());
        verify(works, never()).merge(any());
        verify(works, never()).queueReview(anyLong(), anyLong());
    }

    @Test
    void bootstrapCardSnapshotAndWorkCompletionShareTheCardLockTransaction() {
        var bootstrap = new AnswerCardImpactWork.BootstrapClaim(11, 9007199254740993L, 6, 1, false);
        when(works.discoverBootstrap(50)).thenReturn(1);
        when(works.summarizeBootstrap(50)).thenReturn(1);
        when(works.lockBootstrapState()).thenReturn(1L);
        when(works.claimBootstrap("impact-test", 10, 60)).thenReturn(List.of(bootstrap));
        when(works.lockBootstrapClaim(11, bootstrap.cardId(), "impact-test", 6)).thenReturn(11L);
        when(cards.lockCard(bootstrap.cardId())).thenReturn(card(bootstrap.cardId()));
        when(works.initializeCard(bootstrap.cardId())).thenReturn(2);
        when(works.finishBootstrapCard(11, bootstrap.cardId(), "impact-test", 6)).thenReturn(1);

        assertThat(transactions.discoverBootstrap()).isEqualTo(1);
        var claims = transactions.claimBootstrap("impact-test");
        transactions.initializeCard(claims.getFirst(), "impact-test");
        assertThat(transactions.summarizeBootstrap()).isEqualTo(1);

        InOrder order = inOrder(works, cards);
        order.verify(works).lockBootstrapClaim(11, bootstrap.cardId(), "impact-test", 6);
        order.verify(cards).lockCard(bootstrap.cardId());
        order.verify(works).initializeCard(bootstrap.cardId());
        order.verify(works).finishBootstrapCard(11, bootstrap.cardId(), "impact-test", 6);
        order.verify(works).lockBootstrapState();
        order.verify(works).advanceBootstrapPhase();
        order.verify(works).summarizeBootstrap(50);
    }

    @Test
    void qualificationRefreshLocksTheCardBeforeUpdatingBlockerAndRegisteringDeliveries() {
        var candidate = new AnswerCardImpactWork.Candidate(9007199254740993L, 9007199254740995L);
        when(cards.lockCard(candidate.cardId())).thenReturn(card(candidate.cardId()));
        when(works.refreshBlocker(candidate.cardId(), candidate.baseRevisionId())).thenReturn(1);
        when(works.queueReview(candidate.cardId(), candidate.baseRevisionId())).thenReturn(1);
        when(works.registerReassignmentBatch(candidate.cardId(), candidate.baseRevisionId(), 50)).thenReturn(1);

        assertThat(transactions.refreshQualification(candidate)).isEqualTo(1);

        InOrder order = inOrder(cards, works);
        order.verify(cards).lockCard(candidate.cardId());
        order.verify(works).refreshBlocker(candidate.cardId(), candidate.baseRevisionId());
        order.verify(works).queueReview(candidate.cardId(), candidate.baseRevisionId());
        order.verify(works).registerReassignmentBatch(candidate.cardId(), candidate.baseRevisionId(), 50);
    }

    @Test
    void missingActiveTaskDoesNotQueueReviewOrAdvanceTheReassignmentRecipientCursor() {
        var candidate = new AnswerCardImpactWork.Candidate(31, 37);
        when(cards.lockCard(candidate.cardId())).thenReturn(card(candidate.cardId()));
        when(works.refreshBlocker(candidate.cardId(), candidate.baseRevisionId())).thenReturn(0);

        assertThat(transactions.refreshQualification(candidate)).isZero();

        verify(works, never()).queueReview(candidate.cardId(), candidate.baseRevisionId());
        verify(works, never()).registerReassignmentBatch(anyLong(), anyLong(), anyInt());
    }

    @Test
    void missingQualificationCardDoesNotWriteBlockerHistoryOrNotificationWork() {
        var candidate = new AnswerCardImpactWork.Candidate(17, 19);
        when(cards.lockCard(candidate.cardId())).thenReturn(null);

        assertThatThrownBy(() -> transactions.refreshQualification(candidate))
                .isInstanceOf(IllegalStateException.class);

        verify(works, never()).refreshBlocker(candidate.cardId(), candidate.baseRevisionId());
        verify(works, never()).queueReview(candidate.cardId(), candidate.baseRevisionId());
        verify(works, never()).registerReassignmentBatch(anyLong(), anyLong(), anyInt());
    }

    @Test
    void failedAnalysisKeepsWorkForBoundedRetryAndReportsClaimCount() {
        var claim = claim(3, 0, 5, 1);
        var service = new AnswerCardImpactAnalysisService(transactions, properties);
        when(works.claim(any(), any(Integer.class), any(Integer.class))).thenReturn(List.of(claim));
        when(works.lockClaim(eq(3L), eq(31L), anyString(), eq(5L))).thenThrow(new IllegalStateException("hidden"));

        int count = service.runOnce();

        assertThat(count).isEqualTo(1);
        verify(works).postpone(3, service.owner(), 5, properties.backoffSeconds(1));
    }

    @Test
    void fullPagesStopAtTheConfiguredRoundBudgetAndReleaseForAnotherRun() {
        var bounded = new AnswerCardImpactProperties();
        bounded.setMaxBatchesPerWork(2);
        var batchTransactions = mock(AnswerCardImpactTransaction.class);
        var service = new AnswerCardImpactAnalysisService(batchTransactions, bounded);
        var claim = claim(8, 0, 3, 0);
        when(batchTransactions.claim(service.owner())).thenReturn(List.of(claim));
        when(batchTransactions.batch(claim, service.owner())).thenReturn(false);

        assertThat(service.runOnce()).isEqualTo(1);

        verify(batchTransactions, times(2)).batch(claim, service.owner());
        verify(batchTransactions).release(claim, service.owner());
    }

    @Test
    void impactBudgetsValidateRangesAndCapRetryDelay() {
        var bounded = new AnswerCardImpactProperties();
        bounded.validate();
        assertThat(bounded.backoffSeconds(0)).isEqualTo(30);
        assertThat(bounded.backoffSeconds(1)).isEqualTo(60);
        assertThat(bounded.backoffSeconds(Integer.MAX_VALUE)).isEqualTo(900);
        bounded.setCandidateBatchSize(201);
        assertThatThrownBy(bounded::validate).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void everyImpactBudgetRejectsValuesOutsideItsDocumentedRange() {
        List<Consumer<AnswerCardImpactProperties>> invalidSettings = List.of(
                value -> value.setScanDelayMs(999), value -> value.setMetricsDelayMs(4999),
                value -> value.setClaimLimit(0), value -> value.setCandidateBatchSize(201),
                value -> value.setMaxBatchesPerWork(21), value -> value.setQualificationLimit(0),
                value -> value.setQualificationIntervalSeconds(29), value -> value.setLeaseSeconds(29),
                value -> value.setBackoffInitialSeconds(0), value -> value.setBackoffMaxSeconds(29));

        for (var invalid : invalidSettings) {
            var candidate = new AnswerCardImpactProperties();
            invalid.accept(candidate);
            assertThatThrownBy(candidate::validate).isInstanceOf(IllegalStateException.class);
        }
    }

    @Test
    void pausingInitializationAndQualificationLeavesRealtimeAnalysisAvailable() {
        var properties = new AnswerCardImpactProperties();
        properties.setInitializationEnabled(false);
        properties.setQualificationEnabled(false);
        var pausedTransactions = mock(AnswerCardImpactTransaction.class);
        var service = new AnswerCardImpactAnalysisService(pausedTransactions, properties);
        when(pausedTransactions.claim(service.owner())).thenReturn(List.of());

        assertThat(service.runOnce()).isZero();

        verify(pausedTransactions).claim(service.owner());
        verify(pausedTransactions, never()).discoverBootstrap();
        verify(pausedTransactions, never()).qualificationCandidates();
    }

    @Test
    void disablingEveryAnalysisStageLeavesFactsAndQueuesForLaterRecovery() {
        var properties = new AnswerCardImpactProperties();
        properties.setInitializationEnabled(false);
        properties.setQualificationEnabled(false);
        properties.setAnalysisEnabled(false);
        var pausedTransactions = mock(AnswerCardImpactTransaction.class);
        var service = new AnswerCardImpactAnalysisService(pausedTransactions, properties);

        assertThat(service.runOnce()).isZero();

        org.mockito.Mockito.verifyNoInteractions(pausedTransactions);
    }

    @Test
    void initializationCanRunWhileRealtimeAnalysisIsPaused() {
        var paused = new AnswerCardImpactProperties();
        paused.setAnalysisEnabled(false);
        var bootstrapTransactions = mock(AnswerCardImpactTransaction.class);
        when(bootstrapTransactions.claimBootstrap(anyString())).thenReturn(List.of());
        var service = new AnswerCardImpactAnalysisService(bootstrapTransactions, paused);

        assertThat(service.runOnce()).isZero();

        verify(bootstrapTransactions).discoverBootstrap();
        verify(bootstrapTransactions).claimBootstrap(service.owner());
        verify(bootstrapTransactions).summarizeBootstrap();
        verify(bootstrapTransactions, never()).claim(service.owner());
    }

    private static AnswerCardImpactWork.Claim claim(long id, long after, long token, int attempts) {
        return new AnswerCardImpactWork.Claim(id, 31, after, token, attempts, false);
    }

    private static AnswerCardImpactWork.SourceEvent sourceEvent() {
        return new AnswerCardImpactWork.SourceEvent(31, 15, 21, 2, "PUBLICATION",
                OffsetDateTime.parse("2026-12-19T12:00:00+08:00"));
    }

    private static AnswerCard card(long id) {
        return new AnswerCard(id, 3, 1, 8L, null, OffsetDateTime.parse("2026-12-18T12:00:00+08:00"));
    }

}
