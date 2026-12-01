package com.zhishiku.kb.app.service.impl.conflict;

import com.zhishiku.kb.app.domain.dto.conflict.ConflictAcceptedEvent;
import com.zhishiku.kb.app.enums.conflict.ConflictErrorCode;
import com.zhishiku.kb.app.service.conflict.ConflictCheckRunner;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.concurrent.CompletableFuture;

/** 数据提交后将有界的原检查身份交给后台执行器。 */
@Component
@ConditionalOnProperty(prefix = "kb.document-conflict", name = "enabled", havingValue = "true")
public class ConflictExecutionDispatch {
    private static final Logger LOG = LoggerFactory.getLogger(ConflictExecutionDispatch.class);
    private final ConflictExecutionScheduler scheduler;
    private final ConflictCheckRunner runner;

    public ConflictExecutionDispatch(ConflictExecutionScheduler scheduler, ConflictCheckRunner runner) {
        this.scheduler = scheduler;
        this.runner = runner;
    }

    @EventListener
    public void accepted(ConflictAcceptedEvent event) {
        var committed = new CompletableFuture<Boolean>();
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCompletion(int status) {
                committed.complete(status == STATUS_COMMITTED);
            }
        });
        // 提交前预占执行槽，回滚时唤醒并释放；后台线程只在创建成功后读取记录。
        var submission = scheduler.submit(event.checkId(), () -> {
            if (committed.join()) {
                runner.run(event.checkId());
            }
        },
                checkId -> LOG.warn("冲突检查执行异常，等待原检查恢复 checkId={}", checkId));
        if (submission == ConflictExecutionScheduler.Submission.CAPACITY_EXHAUSTED) {
            throw new ConflictAccessFailure(ConflictErrorCode.CAPACITY_EXHAUSTED, 503);
        }
    }
}
