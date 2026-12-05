package com.zhishiku.kb.app.service.impl.topic;

import com.zhishiku.kb.app.conversation.model.ConversationRow;
import com.zhishiku.kb.app.enums.topic.TopicError;
import com.zhishiku.kb.app.mapper.topic.TopicMapper;
import com.zhishiku.kb.app.service.topic.TopicFailure;
import com.zhishiku.kb.app.service.topic.TopicScopeService;
import com.zhishiku.kb.common.conversation.RequestSignature;
import com.zhishiku.kb.common.domain.dto.topic.TopicScope;
import com.zhishiku.kb.common.enums.topic.ConversationKind;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 只读完整范围；调低创建上限不改变已保存选择。 */
@Service
@RequiredArgsConstructor
public class StoredTopicScopeService implements TopicScopeService {
    private final TopicMapper mapper;

    @Override
    @Transactional(readOnly = true, timeout = 5)
    public TopicScope load(ConversationRow conversation) {
        if (conversation == null || conversation.getId() == null || conversation.getDeletedAt() != null
                || conversation.getKind() != ConversationKind.TOPIC) {
            throw new TopicFailure(TopicError.UNAVAILABLE_TARGET);
        }
        try {
            var header = mapper.find(conversation.getId());
            var members = mapper.members(conversation.getId());
            if (header == null || header.conversationId() != conversation.getId() || members == null
                    || header.memberCount() != members.size()) {
                throw new TopicFailure(TopicError.TOPIC_UNAVAILABLE);
            }
            for (int index = 0; index < members.size(); index++) {
                var member = members.get(index);
                if (member == null || member.conversationId() != conversation.getId() || member.ordinal() != index) {
                    throw new TopicFailure(TopicError.TOPIC_UNAVAILABLE);
                }
            }
            var scope = new TopicScope(header.scopeType(), members.stream().map(member -> member.resourceId()).toList());
            if (!RequestSignature.constantEquals(header.scopeDigest(), scope.digest())) {
                throw new TopicFailure(TopicError.TOPIC_UNAVAILABLE);
            }
            return scope;
        } catch (RuntimeException failure) {
            throw new TopicFailure(TopicError.TOPIC_UNAVAILABLE);
        }
    }
}
