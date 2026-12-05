package com.zhishiku.kb.app.service.topic;

import com.zhishiku.kb.app.conversation.model.ConversationRow;
import com.zhishiku.kb.common.domain.dto.topic.TopicScope;

/** 读取已保存的完整范围，不依赖会话编排服务，不缓存权限事实。 */
public interface TopicScopeService {
    TopicScope load(ConversationRow conversation);
}
