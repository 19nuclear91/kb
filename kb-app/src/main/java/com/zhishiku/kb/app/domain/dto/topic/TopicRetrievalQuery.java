package com.zhishiku.kb.app.domain.dto.topic;

import com.zhishiku.kb.app.search.model.SearchInput;

import java.util.UUID;

/** 在检索AUTHORIZATION预算内从服务端轮次和合格历史构造的查询。 */
public record TopicRetrievalQuery(
        long conversationId,
        UUID turnId,
        String question,
        int candidates,
        int topK,
        TopicSearchScope scope
) {
    public TopicRetrievalQuery {
        if (conversationId <= 0 || turnId == null || scope == null) {
            throw new IllegalArgumentException("专题检索身份缺失");
        }
        SearchInput.validate(question, candidates, topK, 8000);
    }

    @Override
    public String toString() {
        return "TopicRetrievalQuery[redacted]";
    }
}
