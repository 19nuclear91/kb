package com.zhishiku.kb.app.service.impl.conflict;

import com.zhishiku.kb.app.aiusage.AiObservationProperties;
import com.zhishiku.kb.app.domain.conflict.ConflictCheckEntity;
import com.zhishiku.kb.app.domain.conflict.ConflictPairEntity;
import com.zhishiku.kb.app.enums.conflict.ConflictCheckState;
import com.zhishiku.kb.app.enums.conflict.ConflictPairState;
import com.zhishiku.kb.app.enums.conflict.ConflictResultReason;
import com.zhishiku.kb.app.mapper.conflict.KnowledgeConflictMapper;
import com.zhishiku.kb.common.enums.conflict.ConflictUsageStatus;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class ConflictExecutionRecoveryTest {
    private final KnowledgeConflictMapper mapper = mock(KnowledgeConflictMapper.class);
    private final AiObservationProperties usage = mock(AiObservationProperties.class);
    private final PlatformTransactionManager manager = mock(PlatformTransactionManager.class);
    private final Clock clock = Clock.fixed(Instant.parse("2026-12-01T12:00:00Z"), ZoneOffset.UTC);
    private final OffsetDateTime now = OffsetDateTime.now(clock);
    private final ConflictExecutionRecovery recovery = new ConflictExecutionRecovery(mapper, usage, new TransactionTemplate(manager), clock);

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void lostProcessBeforeOrAfterSendIntentPreservesCompletedPairsAndNeverResends(boolean sent) {
        var current = pair(71, sent ? ConflictPairState.RUNNING : ConflictPairState.PENDING);
        current.setSendIntentAt(sent ? now.minusSeconds(61) : null);
        var queued = pair(72, ConflictPairState.PENDING);
        queued.setDeadlineAt(now.plusSeconds(100));
        var completed = pair(70, ConflictPairState.COMPLETED);
        completed.setFinishedAt(now.minusSeconds(70));
        var check = new ConflictCheckEntity();
        check.setId(51L);
        check.setStatus(ConflictCheckState.RUNNING);
        when(mapper.expiredExecutions(now, 0, 20)).thenReturn(List.of(current));
        when(mapper.lockForExecution(51, 71)).thenReturn(check);
        when(mapper.pairByExecution(current.getExecutionId())).thenReturn(current);
        when(mapper.pairs(51)).thenReturn(List.of(completed, current, queued));
        when(usage.getRetentionDays()).thenReturn(30);
        when(manager.getTransaction(any())).thenAnswer(call -> new SimpleTransactionStatus());
        when(mapper.finishPair(anyLong(), anyLong(), any(), any(), any(), any(), any())).thenReturn(1);
        when(mapper.finalizeUsage(any(), any(), any(), any(), any(), any(), any())).thenReturn(1);
        when(mapper.updateCheckState(anyLong(), any(), any(), any(), any(), any())).thenReturn(1);

        recovery.recover();

        verify(manager).commit(any());
        verify(mapper).finalizeUsage(current.getUsageId(), sent ? ConflictUsageStatus.UNKNOWN : ConflictUsageStatus.NOT_INVOKED,
                null, null, null, now, sent ? null : now.plusDays(30));
        verify(mapper).finishPair(72, 129, ConflictPairState.PENDING, ConflictPairState.UNAVAILABLE, ConflictResultReason.TIMEOUT, now, null);
        verify(mapper).updateCheckState(51, ConflictCheckState.RUNNING, ConflictCheckState.INCOMPLETE, null, now, now.plusDays(180));
        verify(mapper, never()).finishPair(eq(70L), anyLong(), any(), any(), any(), any(), any());
        verify(mapper, never()).recordSendIntent(anyLong(), anyLong(), any(), any());
    }

    @Test
    void shutdownStopsRecoveryAndSettlementScans() {
        recovery.close();
        recovery.recover();
        var settlements = mock(ConflictSettlementService.class);
        var maintenance = new ConflictUsageMaintenance(mapper, settlements);
        maintenance.close();
        maintenance.reconcile();
        verifyNoInteractions(mapper, settlements);
    }

    @Test
    void settlementFailureInFirstPageDoesNotStarveLaterRows() {
        var settlements = mock(ConflictSettlementService.class);
        var maintenance = new ConflictUsageMaintenance(mapper, settlements);
        var page = java.util.stream.IntStream.range(0, 20).mapToObj(value -> new UUID(0, value + 1)).toList();
        when(mapper.pendingSettlements(null, 20)).thenReturn(page);
        when(mapper.pendingSettlements(page.getLast(), 20)).thenReturn(List.of(new UUID(0, 21)));
        org.mockito.Mockito.doThrow(new IllegalStateException("lost receipt")).when(settlements).settle(page.getFirst());
        maintenance.reconcile();
        maintenance.reconcile();
        verify(settlements).settle(new UUID(0, 21));
    }

    private ConflictPairEntity pair(long id, ConflictPairState state) {
        var pair = new ConflictPairEntity();
        pair.setId(id);
        pair.setCheckId(51L);
        pair.setGeneration(129L);
        pair.setExecutionId(UUID.randomUUID());
        pair.setUsageId(UUID.randomUUID());
        pair.setStatus(state);
        pair.setDeadlineAt(now.minusSeconds(1));
        return pair;
    }
}
