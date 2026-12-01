package com.zhishiku.kb.app.domain.dto.conflict;

import java.util.List;
import java.util.UUID;

/** 已解析为数据库 Long ID 的创建意图，供服务层鉴权、幂等和事务受理使用。 */
public record ConflictCheckIntent(
        UUID requestId,
        long ownerUserId,
        Source main,
        List<Source> references,
        String payloadHash
) {
    /** 一份客户端明确选择并由服务端校验当前发布状态的来源。 */
    public record Source(
            long documentId,
            long versionId,
            long applicabilityRevision
    ) {
    }

    public ConflictCheckIntent {
        references = List.copyOf(references);
    }
}
