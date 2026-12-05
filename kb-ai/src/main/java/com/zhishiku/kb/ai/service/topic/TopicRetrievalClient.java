package com.zhishiku.kb.ai.service.topic;

import com.zhishiku.kb.ai.chat.RetrievalClient;
import com.zhishiku.kb.ai.conversation.ExecutionKey;
import reactor.core.publisher.Mono;

import java.util.List;
import java.util.UUID;

/** 专题只通过当前用户身份和原执行资格获取服务端限定材料。 */
public interface TopicRetrievalClient {
    Mono<List<RetrievalClient.Citation>> retrieve(ExecutionKey key, String scopeDigest, List<UUID> historyIds, String token);
}
