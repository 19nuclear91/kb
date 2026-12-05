package com.zhishiku.kb.app.domain.dto.topic;

/** 已应用当前资格后的候选元数据，不带正文。 */
public record TopicCandidateRow(
        long id,
        String label,
        String spaceName
) {
}
