package com.zhishiku.kb.app.service.impl.conflict;

import jakarta.annotation.PreDestroy;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** 已到期内容不可继续读取；定期有界清理正文及已过保留期的无引用用量。 */
@Component
@RequiredArgsConstructor
@ConditionalOnProperty(prefix = "kb.document-conflict", name = "enabled", havingValue = "true")
public class ConflictContentMaintenance {
    private final ConflictContentService contents;
    private volatile boolean closed;

    @Scheduled(fixedDelay = 60000)
    public void clean() {
        if (closed) {
            return;
        }
        try {
            contents.expireBatch();
        } catch (RuntimeException unavailable) {
            // 事务整体回滚，下一轮重核原到期记录；不记录个人内容。
        }
    }

    @PreDestroy
    public void close() {
        closed = true;
    }
}
