package com.zhishiku.kb.app.service.impl.conflict;

import com.zhishiku.kb.app.aiusage.AiObservationProperties;
import com.zhishiku.kb.app.domain.conflict.ConflictUsageEntity;
import com.zhishiku.kb.app.mapper.conflict.KnowledgeConflictMapper;
import com.zhishiku.kb.common.domain.dto.conflict.ConflictProtocol;
import com.zhishiku.kb.common.enums.conflict.ConflictSettlementStatus;
import com.zhishiku.kb.common.enums.conflict.ConflictUsageStatus;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.OffsetDateTime;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ConflictSettlementServiceTest {
    private final KnowledgeConflictMapper mapper = mock(KnowledgeConflictMapper.class);
    private final ConflictAiClient ai = mock(ConflictAiClient.class);
    private final AiObservationProperties properties = mock(AiObservationProperties.class);
    private final PlatformTransactionManager manager = mock(PlatformTransactionManager.class);
    private final ConflictSettlementService service = new ConflictSettlementService(mapper, ai, properties, new TransactionTemplate(manager));
    private final ConflictUsageEntity usage = new ConflictUsageEntity();

    @BeforeEach
    void setup() {
        usage.setUsageId(UUID.randomUUID());
        usage.setExecutionDigest("a".repeat(64));
        usage.setDepartmentId(42L);
        usage.setReservationTokens(100L);
        usage.setSettlementId(UUID.randomUUID());
        usage.setUsageStatus(ConflictUsageStatus.UNKNOWN);
        usage.setSettlementStatus(ConflictSettlementStatus.PENDING);
        usage.setExecutionFinalizedAt(OffsetDateTime.now());
        when(mapper.lockUsage(usage.getUsageId())).thenReturn(usage);
        when(properties.getRetentionDays()).thenReturn(30);
        when(manager.getTransaction(any())).thenAnswer(call -> new SimpleTransactionStatus());
        when(mapper.confirmLateUsage(any(), any(), any(), any(), any())).thenReturn(1);
        when(mapper.updateUsageSettlement(any(), any(), any(), any(), any(), any(), any())).thenAnswer(call -> {
            usage.setSettlementStatus(call.getArgument(2));
            usage.setSettlementReceipt(call.getArgument(4));
            usage.setSettledAt(call.getArgument(5));
            usage.setRetentionUntil(call.getArgument(6));
            return 1;
        });
    }

    @Test
    void lostReceiptUsesOriginalSettlementAndWorksWithoutAnyPersonalContent() {
        var response = new ConflictProtocol.Settlement(usage.getUsageId(), usage.getSettlementId(),
                ConflictSettlementStatus.SETTLED, ConflictUsageStatus.KNOWN, 18000L, 200L, "b".repeat(64));
        when(ai.settle(any())).thenThrow(new IllegalStateException("lost reply")).thenReturn(response);
        assertThatThrownBy(() -> service.settle(usage.getUsageId())).hasMessage("lost reply");
        assertThat(usage.getSettlementStatus()).isEqualTo(ConflictSettlementStatus.PENDING);
        service.settle(usage.getUsageId());
        service.settle(usage.getUsageId());
        var captured = org.mockito.ArgumentCaptor.forClass(ConflictProtocol.Settle.class);
        verify(ai, times(2)).settle(captured.capture());
        assertThat(captured.getAllValues().get(0)).isEqualTo(captured.getAllValues().get(1));
        verify(mapper).confirmLateUsage(usage.getUsageId(), ConflictUsageStatus.KNOWN, 18000L, 200L, 18200L);
        assertThat(usage.getRetentionUntil()).isEqualTo(usage.getSettledAt().plusDays(30));
        verify(mapper, never()).sources(anyLong());
        verify(mapper, never()).pairs(anyLong());
    }

    @Test
    void unknownRemainsUnknownEvenAfterBudgetSettlementAndNoReliableTokensAreInvented() {
        when(ai.settle(any())).thenReturn(new ConflictProtocol.Settlement(usage.getUsageId(), usage.getSettlementId(),
                ConflictSettlementStatus.SETTLED, ConflictUsageStatus.UNKNOWN, null, null, "b".repeat(64)));
        service.settle(usage.getUsageId());
        assertThat(usage.getUsageStatus()).isEqualTo(ConflictUsageStatus.UNKNOWN);
        assertThat(usage.getPromptTokens()).isNull();
        verify(mapper, never()).confirmLateUsage(any(), any(), any(), any(), any());
        assertThat(usage.getSettlementStatus()).isEqualTo(ConflictSettlementStatus.SETTLED);
    }

    @Test
    void disagreeingKnownUsageMovesToReviewAndKeepsKnownZero() {
        usage.setUsageStatus(ConflictUsageStatus.KNOWN);
        usage.setPromptTokens(0L);
        usage.setCompletionTokens(0L);
        when(ai.settle(any())).thenReturn(new ConflictProtocol.Settlement(usage.getUsageId(), usage.getSettlementId(),
                ConflictSettlementStatus.SETTLED, ConflictUsageStatus.UNKNOWN, null, null, "b".repeat(64)));
        service.settle(usage.getUsageId());
        verify(mapper).updateUsageSettlement(eq(usage.getUsageId()), eq(ConflictSettlementStatus.PENDING),
                eq(ConflictSettlementStatus.REVIEW), eq(usage.getSettlementId()), isNull(), isNull(), isNull());
        assertThat(usage.getPromptTokens()).isZero();
        assertThat(usage.getRetentionUntil()).isNull();
    }
}
