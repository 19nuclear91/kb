package com.zhishiku.kb.app.service.impl.conflict;

import com.zhishiku.kb.app.aiusage.AiObservationProperties;
import com.zhishiku.kb.app.domain.conflict.ConflictPairEntity;
import com.zhishiku.kb.app.enums.conflict.ConflictCheckState;
import com.zhishiku.kb.app.enums.conflict.ConflictPairState;
import com.zhishiku.kb.app.enums.conflict.ConflictResultReason;
import com.zhishiku.kb.app.mapper.conflict.KnowledgeConflictMapper;
import com.zhishiku.kb.common.enums.conflict.ConflictUsageStatus;
import jakarta.annotation.PreDestroy;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.time.OffsetDateTime;

/** 超期与失联恢复只收敛原执行事实；从不调模型，结算由独立扫描继续核对。 */
@Component
@ConditionalOnProperty(prefix = "kb.document-conflict", name = "enabled", havingValue = "true")
public class ConflictExecutionRecovery {
    private final KnowledgeConflictMapper mapper;
    private final AiObservationProperties usageSettings;
    private final TransactionTemplate transactions;
    private final Clock clock;
    private volatile boolean closed;
    private long afterId;

    @Autowired
    public ConflictExecutionRecovery(KnowledgeConflictMapper mapper, AiObservationProperties usageSettings,
                                     TransactionTemplate transactions) {
        this(mapper, usageSettings, transactions, Clock.systemUTC());
    }

    ConflictExecutionRecovery(KnowledgeConflictMapper mapper, AiObservationProperties usageSettings,
                              TransactionTemplate transactions, Clock clock) {
        this.mapper = mapper;
        this.usageSettings = usageSettings;
        this.transactions = transactions;
        this.clock = clock;
    }

    @Scheduled(fixedDelay = 5000)
    public void recover() {
        if (closed) {
            return;
        }
        try {
            var page = mapper.expiredExecutions(OffsetDateTime.now(clock), afterId, 20);
            afterId = page.size() < 20 ? 0 : page.getLast().getId();
            for (var candidate : page) {
                if (closed) {
                    return;
                }
                try {
                    transactions.executeWithoutResult(transaction -> expire(candidate));
                } catch (RuntimeException unavailable) {
                    // 单检查事务失败则回滚，后续扫描继续核对该身份，不重发。
                }
            }
        } catch (RuntimeException unavailable) {
            // 不把无法读取状态解释为已完成或零用量。
        }
    }

    private void expire(ConflictPairEntity candidate) {
        var check = mapper.lockForExecution(candidate.getCheckId(), candidate.getId());
        if (check == null || check.getStatus() != ConflictCheckState.PENDING && check.getStatus() != ConflictCheckState.RUNNING) {
            return;
        }
        var original = mapper.pairByExecution(candidate.getExecutionId());
        var now = OffsetDateTime.now(clock);
        if (original == null || !candidate.getId().equals(original.getId()) || !candidate.getGeneration().equals(original.getGeneration())
                || original.getFinishedAt() != null || original.getDeadlineAt().isAfter(now)) {
            return;
        }
        for (var pair : mapper.pairs(check.getId())) {
            if (pair.getStatus() != ConflictPairState.PENDING && pair.getStatus() != ConflictPairState.RUNNING) {
                continue;
            }
            boolean sent = pair.getSendIntentAt() != null;
            requireUpdate(mapper.finishPair(pair.getId(), pair.getGeneration(), pair.getStatus(), sent ? ConflictPairState.FAILED
                    : ConflictPairState.UNAVAILABLE, ConflictResultReason.TIMEOUT, now, null));
            requireUpdate(mapper.finalizeUsage(pair.getUsageId(), sent ? ConflictUsageStatus.UNKNOWN : ConflictUsageStatus.NOT_INVOKED,
                    null, null, null, now, sent ? null : now.plusDays(usageSettings.getRetentionDays())));
        }
        requireUpdate(mapper.updateCheckState(check.getId(), check.getStatus(), ConflictCheckState.INCOMPLETE, null, now, now.plusDays(180)));
    }

    private static void requireUpdate(int count) {
        if (count != 1) {
            throw new IllegalStateException("原执行收尾未确认");
        }
    }

    @PreDestroy
    public void close() {
        closed = true;
    }
}
