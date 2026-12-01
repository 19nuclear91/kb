package com.zhishiku.kb.app.service.impl.conflict;

import com.zhishiku.kb.app.mapper.conflict.KnowledgeConflictMapper;
import jakarta.annotation.PreDestroy;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** 每轮最多核对20笔原结算；单笔失败保留待确认，不创建新执行。 */
@Component
@RequiredArgsConstructor
@ConditionalOnProperty(prefix = "kb.document-conflict", name = "enabled", havingValue = "true")
public class ConflictUsageMaintenance {
    private final KnowledgeConflictMapper mapper;
    private final ConflictSettlementService settlements;
    private volatile boolean closed;
    private java.util.UUID after;

    @Scheduled(fixedDelay = 5000)
    public void reconcile() {
        if (closed) {
            return;
        }
        try {
            var page = mapper.pendingSettlements(after, 20);
            after = page.size() < 20 ? null : page.getLast();
            for (var usageId : page) {
                if (closed) {
                    return;
                }
                try {
                    settlements.settle(usageId);
                } catch (RuntimeException unavailable) {
                    // 用量行保留原PENDING，下一轮核对原回执；不记录正文或供应商错误。
                }
            }
        } catch (RuntimeException unavailable) {
            // 扫描不可用时保持原事实，下一轮继续有界核对。
        }
    }

    @PreDestroy
    public void close() {
        closed = true;
    }
}
