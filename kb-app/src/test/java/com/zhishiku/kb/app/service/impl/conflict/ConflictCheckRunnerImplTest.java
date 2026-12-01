package com.zhishiku.kb.app.service.impl.conflict;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.zhishiku.kb.app.aiusage.AiObservationProperties;
import com.zhishiku.kb.app.config.KnowledgeConflictProperties;
import com.zhishiku.kb.app.domain.conflict.ConflictCheckEntity;
import com.zhishiku.kb.app.domain.conflict.ConflictPairEntity;
import com.zhishiku.kb.app.domain.conflict.ConflictUsageEntity;
import com.zhishiku.kb.app.enums.conflict.ConflictCheckState;
import com.zhishiku.kb.app.enums.conflict.ConflictPairState;
import com.zhishiku.kb.app.enums.conflict.ConflictResultReason;
import com.zhishiku.kb.app.mapper.conflict.KnowledgeConflictMapper;
import com.zhishiku.kb.common.domain.dto.conflict.ConflictProtocol;
import com.zhishiku.kb.common.enums.conflict.ConflictAnalysisStatus;
import com.zhishiku.kb.common.enums.conflict.ConflictUsageStatus;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class ConflictCheckRunnerImplTest {
    private final KnowledgeConflictMapper mapper = mock(KnowledgeConflictMapper.class);
    private final ConflictPreflightService preflight = mock(ConflictPreflightService.class);
    private final ConflictAiClient ai = mock(ConflictAiClient.class);
    private final PlatformTransactionManager tx = mock(PlatformTransactionManager.class);
    private final ObjectMapper json = new ObjectMapper().findAndRegisterModules();
    private final KnowledgeConflictProperties settings = new KnowledgeConflictProperties();
    private final ConflictCheckRunnerImpl runner = new ConflictCheckRunnerImpl(mapper, preflight, ai,
            settings, mock(AiObservationProperties.class), json, new TransactionTemplate(tx));
    private final ConflictCheckEntity check = new ConflictCheckEntity();
    private final ConflictPairEntity pair = new ConflictPairEntity();

    @BeforeEach
    void activePair() {
        check.setId(51L);
        check.setStatus(ConflictCheckState.PENDING);
        pair.setCheckId(51L);
        pair.setId(73L);
        pair.setExecutionId(UUID.randomUUID());
        pair.setUsageId(UUID.randomUUID());
        pair.setStatus(ConflictPairState.PENDING);
        pair.setGeneration(129L);
        pair.setDeadlineAt(OffsetDateTime.now().plusMinutes(5));
        when(mapper.activeCheck(51)).thenReturn(true);
        when(mapper.pairs(51)).thenReturn(List.of(pair));
        when(mapper.lockForExecution(51, 73)).thenReturn(check);
        when(mapper.pairByExecution(pair.getExecutionId())).thenReturn(pair);
        when(tx.getTransaction(any())).thenAnswer(call -> new SimpleTransactionStatus());
        var usage = new ConflictUsageEntity();
        usage.setDepartmentId(82L);
        when(mapper.lockUsage(pair.getUsageId())).thenReturn(usage);
        when(preflight.prepare(51, 73)).thenReturn(mock(ConflictPreflightService.PreparedPair.class));
        when(mapper.updateCheckState(eq(51L), any(), any(), any(), isNull(), isNull())).thenReturn(1);
        when(mapper.recordSendIntent(eq(73L), eq(129L), any(), any())).thenAnswer(call -> {
            pair.setSendIntentAt(call.getArgument(2));
            pair.setDeadlineAt(call.getArgument(3));
            pair.setStatus(ConflictPairState.RUNNING);
            return 1;
        });
        when(mapper.markUsageIntent(eq(pair.getUsageId()), anyLong(), any())).thenReturn(1);
    }

    @Test
    void commitsOnceBeforeSendingAndNeverReplaysLostResponse() {
        settings.setResponseBytesLimit(4096);
        when(ai.run(any(), any())).thenAnswer(call -> {
            var command = json.readValue((byte[]) call.getArgument(0), ConflictProtocol.Run.class);
            assertThat(command.executionId()).isEqualTo(pair.getExecutionId());
            assertThat(command.deadline()).isEqualTo(pair.getDeadlineAt().toInstant());
            assertThat(command.maxResponseBytes()).isEqualTo(4096);
            throw new IllegalStateException("lost response");
        });
        assertThatThrownBy(() -> runner.run(51)).hasMessage("lost response");
        runner.run(51);
        var order = inOrder(mapper, tx, ai);
        order.verify(mapper).markUsageIntent(eq(pair.getUsageId()), anyLong(), any());
        order.verify(tx).commit(any());
        order.verify(ai).run(any(), any());
        verify(ai).run(any(), any());
    }

    @Test
    void resultRejectedByConfiguredFindingLimitStillKeepsReliableUsage() {
        settings.setFindingLimit(1);
        var findings = List.of(mock(ConflictProtocol.Finding.class), mock(ConflictProtocol.Finding.class));
        when(ai.run(any(), any())).thenReturn(new ConflictProtocol.Outcome(ConflictAnalysisStatus.COMPLETED, null,
                ConflictUsageStatus.KNOWN, 18000L, 20L, new ConflictProtocol.Result(findings)));
        when(mapper.finishPair(eq(73L), eq(129L), eq(ConflictPairState.RUNNING), eq(ConflictPairState.FAILED),
                eq(ConflictResultReason.OUTPUT_INVALID), any(), isNull())).thenReturn(1);
        when(mapper.finalizeUsage(eq(pair.getUsageId()), eq(ConflictUsageStatus.KNOWN), eq(18000L), eq(20L), eq(18020L), any(), isNull())).thenReturn(1);
        runner.run(51);
        verify(mapper).finalizeUsage(eq(pair.getUsageId()), eq(ConflictUsageStatus.KNOWN), eq(18000L), eq(20L), eq(18020L), any(), isNull());
        verify(mapper, never()).insertFinding(any());
        verify(ai).run(any(), any());
    }

    @Test
    void rejectsAnExpiredQueuedPairWithoutPreparingOrSendingMaterials() {
        pair.setDeadlineAt(OffsetDateTime.now().minusSeconds(1));
        when(mapper.finishPair(eq(73L), eq(129L), eq(ConflictPairState.PENDING), eq(ConflictPairState.UNAVAILABLE),
                eq(ConflictResultReason.TIMEOUT), any(), isNull())).thenReturn(1);
        when(mapper.finalizeUsage(eq(pair.getUsageId()), eq(ConflictUsageStatus.NOT_INVOKED), isNull(), isNull(),
                isNull(), any(), any())).thenReturn(1);
        runner.run(51);
        verifyNoInteractions(preflight, ai);
        verify(mapper, never()).markUsageIntent(any(), anyLong(), any());
    }

    @Test
    void revokedDeliveryDiscardsContentAndKeepsKnownUsage() {
        when(ai.run(any(), any())).thenReturn(new ConflictProtocol.Outcome(ConflictAnalysisStatus.COMPLETED,
                null, ConflictUsageStatus.KNOWN, 421L, 9L, new ConflictProtocol.Result(List.of())));
        doThrow(new ConflictPreflightFailure(ConflictPreflightFailure.Reason.SOURCE_CHANGED)).when(preflight)
                .requireCurrentPermit(51, 73, pair.getExecutionId(), 129);
        when(mapper.finishPair(eq(73L), eq(129L), eq(ConflictPairState.RUNNING), eq(ConflictPairState.FAILED),
                eq(ConflictResultReason.SOURCE_CHANGED_DURING_EXECUTION), any(), isNull())).thenReturn(1);
        when(mapper.finalizeUsage(eq(pair.getUsageId()), eq(ConflictUsageStatus.KNOWN), eq(421L), eq(9L), eq(430L),
                any(), isNull())).thenReturn(1);
        runner.run(51);
        verify(mapper).finalizeUsage(eq(pair.getUsageId()), eq(ConflictUsageStatus.KNOWN), eq(421L), eq(9L),
                eq(430L), any(), isNull());
        verify(mapper, never()).insertFinding(any());
    }
}
