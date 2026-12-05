package com.zhishiku.kb.app.service.topic;

import com.zhishiku.kb.app.domain.req.topic.TopicRequests;
import com.zhishiku.kb.app.domain.vo.topic.TopicViews;
import com.zhishiku.kb.common.enums.topic.TopicScopeType;

/** 本人专题创建、范围投影及有界候选入口。 */
public interface TopicWorkspaceService {
    TopicViews.Options options(long user);

    TopicViews.Created create(long user, TopicRequests.Create request);

    TopicViews.Scope scope(long user, long conversationId);

    TopicViews.Candidates candidates(long user, TopicScopeType type, TopicRequests.Candidates request);
}
