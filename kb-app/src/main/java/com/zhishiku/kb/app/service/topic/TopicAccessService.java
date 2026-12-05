package com.zhishiku.kb.app.service.topic;

import com.zhishiku.kb.app.auth.service.PermissionService;
import com.zhishiku.kb.app.domain.vo.topic.TopicViews;
import com.zhishiku.kb.common.conversation.SourceKey;
import com.zhishiku.kb.common.domain.dto.topic.TopicScope;

import java.util.List;
import java.util.Set;

/** 当前范围成员与当前授权分开计算，每次读取重核，不保留名称缓存。 */
public interface TopicAccessService {
    void requireSelectable(PermissionService.PrincipalHandle handle, TopicScope topic);

    List<TopicViews.Member> members(PermissionService.PrincipalHandle handle, TopicScope topic);

    Set<SourceKey> eligible(PermissionService.PrincipalHandle handle, TopicScope topic, Set<SourceKey> sources);
}
