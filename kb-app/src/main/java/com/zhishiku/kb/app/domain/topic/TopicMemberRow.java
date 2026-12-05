package com.zhishiku.kb.app.domain.topic;

/** kb_conversation_topic_member 表：原始选择顺序及资源身份，不存资源名称或授权快照。 */
public record TopicMemberRow(
        /** 关联专题头及其唯一私有会话ID。 */
        long conversationId,
        /** 原选择位置，从0连续编号。 */
        int ordinal,
        /** 由专题类型决定的空间或文档正整数ID。 */
        long resourceId
) {
}
