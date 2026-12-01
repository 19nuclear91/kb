package com.zhishiku.kb.app.service.impl.conflict;

import com.zhishiku.kb.app.domain.conflict.ConflictPairEntity;
import com.zhishiku.kb.app.enums.conflict.ConflictPairState;

import java.util.Comparator;
import java.util.List;

/** 一个检查内按固定比较对顺序执行；未确认的原发送意图阻止后续对启动。 */
public final class ConflictCheckSequence {
    public void run(long checkId, PairStore store, PairProcessor processor) {
        if (checkId < 1 || store == null || processor == null || !store.isActive(checkId)) {
            return;
        }
        List<ConflictPairEntity> pairs = store.pairs(checkId);
        if (pairs == null || pairs.stream().anyMatch(pair -> pair == null || pair.getId() == null)) {
            return;
        }
        for (ConflictPairEntity pair : pairs.stream().sorted(Comparator.comparing(ConflictPairEntity::getId)).toList()) {
            if (!store.isActive(checkId)) {
                return;
            }
            if (pair.getStatus() == null) {
                return;
            }
            if (terminal(pair.getStatus())) {
                continue;
            }
            if (pair.getStatus() != ConflictPairState.PENDING || pair.getSendIntentAt() != null) {
                return;
            }
            if (!processor.process(checkId, pair) || !store.isActive(checkId)) {
                return;
            }
        }
    }

    private static boolean terminal(ConflictPairState state) {
        return state == ConflictPairState.COMPLETED || state == ConflictPairState.UNAVAILABLE
                || state == ConflictPairState.FAILED || state == ConflictPairState.CANCELLED;
    }

    public interface PairStore {
        boolean isActive(long checkId);

        List<ConflictPairEntity> pairs(long checkId);
    }

    @FunctionalInterface
    public interface PairProcessor {
        /** true 表示该对已确认终结；false 表示状态未知，必须停止本次检查并等待核对。 */
        boolean process(long checkId, ConflictPairEntity pair);
    }
}
