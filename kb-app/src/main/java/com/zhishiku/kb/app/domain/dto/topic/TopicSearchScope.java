package com.zhishiku.kb.app.domain.dto.topic;

import com.zhishiku.kb.common.conversation.RequestSignature;
import com.zhishiku.kb.common.domain.dto.topic.TopicScope;
import com.zhishiku.kb.common.enums.topic.TopicScopeType;

import java.util.List;

/** 已校验的专题检索约束，与PermissionScope授权集合独立，不允许无范围实例。 */
public record TopicSearchScope(
        TopicScopeType type,
        List<Long> ids,
        String scopeDigest
) {
    public TopicSearchScope {
        var scope = new TopicScope(type, ids);
        if (!RequestSignature.constantEquals(scope.digest(), scopeDigest)) {
            throw new IllegalArgumentException("专题范围摘要不一致");
        }
        ids = scope.ids();
    }

    public static TopicSearchScope from(TopicScope scope) {
        if (scope == null) {
            throw new IllegalArgumentException("专题范围缺失");
        }
        return new TopicSearchScope(scope.type(), scope.ids(), scope.digest());
    }

    @Override
    public String toString() {
        return "TopicSearchScope[redacted]";
    }
}
