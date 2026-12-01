package com.zhishiku.kb.app.service.impl.conflict;

import com.zhishiku.kb.app.aiusage.AiObservationProperties;
import com.zhishiku.kb.app.domain.conflict.ConflictUsageEntity;
import com.zhishiku.kb.app.mapper.conflict.KnowledgeConflictMapper;
import com.zhishiku.kb.common.domain.dto.conflict.ConflictProtocol;
import com.zhishiku.kb.common.enums.conflict.ConflictSettlementStatus;
import com.zhishiku.kb.common.enums.conflict.ConflictUsageStatus;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Objects;
import java.util.UUID;

/** 结算只依赖独立用量行；个人正文被清理后仍能核对原额度，不重发生成。 */
@Service
@RequiredArgsConstructor
@ConditionalOnProperty(prefix = "kb.document-conflict", name = "enabled", havingValue = "true")
public class ConflictSettlementService {
    private final KnowledgeConflictMapper mapper;
    private final ConflictAiClient ai;
    private final AiObservationProperties settings;
    private final TransactionTemplate transactions;

    public void settle(UUID usageId) {
        var command = transactions.execute(transaction -> {
            var row = mapper.lockUsage(usageId);
            if (!pending(row) || row.getExecutionFinalizedAt() == null || row.getSettlementId() == null) {
                return null;
            }
            return new ConflictProtocol.Settle(row.getExecutionDigest(), row.getUsageId(), row.getDepartmentId(),
                    row.getReservationTokens(), row.getSettlementId(), row.getUsageStatus(), row.getPromptTokens(),
                    row.getCompletionTokens(), row.getSettlementStatus());
        });
        if (command == null) {
            return;
        }
        var result = ai.settle(command);
        transactions.executeWithoutResult(transaction -> confirm(command, result));
    }

    private void confirm(ConflictProtocol.Settle command, ConflictProtocol.Settlement result) {
        var row = mapper.lockUsage(command.usageId());
        if (!pending(row) || !Objects.equals(command.settlementId(), row.getSettlementId())) {
            return;
        }
        if (result == null || !command.usageId().equals(result.usageId()) || !command.settlementId().equals(result.settlementId())
                || result.status() == null || result.usageStatus() == null) {
            throw new IllegalStateException("原结算回执无效");
        }
        if (result.status() == ConflictSettlementStatus.PENDING || result.status() == ConflictSettlementStatus.RESERVED) {
            return;
        }
        if (result.status() == ConflictSettlementStatus.REVIEW || !compatible(row, result)) {
            update(row, ConflictSettlementStatus.REVIEW, null, null, null);
            return;
        }
        if (result.receipt() == null || !result.receipt().matches("[0-9a-f]{64}")
                || (result.status() == ConflictSettlementStatus.NOT_REQUIRED) != (result.usageStatus() == ConflictUsageStatus.NOT_INVOKED)) {
            throw new IllegalStateException("原结算回执无效");
        }
        if (row.getUsageStatus() == ConflictUsageStatus.UNKNOWN && result.usageStatus() != ConflictUsageStatus.UNKNOWN) {
            long total = result.usageStatus() == ConflictUsageStatus.KNOWN
                    ? Math.addExact(result.promptTokens(), result.completionTokens()) : 0;
            requireUpdate(mapper.confirmLateUsage(row.getUsageId(), result.usageStatus(), result.promptTokens(), result.completionTokens(),
                    result.usageStatus() == ConflictUsageStatus.KNOWN ? total : null));
        }
        var now = OffsetDateTime.now(ZoneOffset.UTC);
        update(row, result.status(), result.receipt(), now, now.plusDays(settings.getRetentionDays()));
    }

    private static boolean compatible(ConflictUsageEntity row, ConflictProtocol.Settlement result) {
        if (result.usageStatus() == ConflictUsageStatus.KNOWN) {
            if (result.promptTokens() == null || result.completionTokens() == null || result.promptTokens() < 0
                    || result.completionTokens() < 0 || result.promptTokens() > Long.MAX_VALUE - result.completionTokens()) {
                return false;
            }
        } else if (result.promptTokens() != null || result.completionTokens() != null) {
            return false;
        }
        return row.getUsageStatus() == ConflictUsageStatus.UNKNOWN || row.getUsageStatus() == result.usageStatus()
                && Objects.equals(row.getPromptTokens(), result.promptTokens()) && Objects.equals(row.getCompletionTokens(), result.completionTokens());
    }

    private void update(ConflictUsageEntity row, ConflictSettlementStatus state, String receipt, OffsetDateTime at, OffsetDateTime retention) {
        requireUpdate(mapper.updateUsageSettlement(row.getUsageId(), row.getSettlementStatus(), state,
                row.getSettlementId(), receipt, at, retention));
    }

    private static boolean pending(ConflictUsageEntity row) {
        return row != null && (row.getSettlementStatus() == ConflictSettlementStatus.PENDING
                || row.getSettlementStatus() == ConflictSettlementStatus.RESERVED || row.getSettlementStatus() == ConflictSettlementStatus.REVIEW);
    }

    private static void requireUpdate(int count) {
        if (count != 1) {
            throw new IllegalStateException("原结算状态未确认");
        }
    }
}
