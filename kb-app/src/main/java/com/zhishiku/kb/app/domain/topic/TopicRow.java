package com.zhishiku.kb.app.domain.topic;

import com.zhishiku.kb.common.enums.topic.TopicScopeType;

/** kb_conversation_topic 表：本人专题不可变范围的类型、数量及完整性摘要。 */
public record TopicRow(
        /** 关联唯一私有会话ID，也是专题ID。 */
        long conversationId,
        /** SPACES空间动态成员；DOCUMENTS固定文档集合。 */
        TopicScopeType scopeType,
        /** 原选择数量，空间1至5个、文档1至50份。 */
        int memberCount,
        /** TOPIC_SCOPE_V1编码的SHA-256小写十六进制摘要。 */
        String scopeDigest
) {
}
