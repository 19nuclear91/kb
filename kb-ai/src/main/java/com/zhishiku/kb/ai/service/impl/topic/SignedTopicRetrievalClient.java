package com.zhishiku.kb.ai.service.impl.topic;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.zhishiku.kb.ai.chat.AiProperties;
import com.zhishiku.kb.ai.chat.RetrievalClient;
import com.zhishiku.kb.ai.chat.RetrievalFailure;
import com.zhishiku.kb.ai.chat.RetrievalProperties;
import com.zhishiku.kb.ai.config.TopicProtocolJson;
import com.zhishiku.kb.ai.conversation.ExecutionKey;
import com.zhishiku.kb.ai.conversation.config.ConversationProperties;
import com.zhishiku.kb.ai.service.topic.TopicContextChangedException;
import com.zhishiku.kb.ai.service.topic.TopicRetrievalClient;
import com.zhishiku.kb.common.conversation.RequestSignature;
import com.zhishiku.kb.common.domain.dto.topic.TopicProtocol;
import com.zhishiku.kb.common.security.AccountRevokedException;
import org.reactivestreams.Subscription;
import org.springframework.core.io.buffer.DataBuffer;
import org.springframework.core.io.buffer.DataBufferLimitException;
import org.springframework.core.io.buffer.DataBufferUtils;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Service;
import org.springframework.web.reactive.function.client.ClientResponse;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.BaseSubscriber;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;

/** 独立检索等待及字节预算，不自动重试、不读取错误正文、不回退普通检索。 */
@Service
public class SignedTopicRetrievalClient implements TopicRetrievalClient {
    private static final String PATH = "/internal/conversations/retrieve-topic-v1";
    private static final ObjectMapper JSON = TopicProtocolJson.mapper();
    private final WebClient client;
    private final AiProperties ai;
    private final RetrievalProperties limits;
    private final ConversationProperties properties;

    public SignedTopicRetrievalClient(WebClient.Builder builder, AiProperties ai, RetrievalProperties limits,
                                      ConversationProperties properties) {
        this.ai = ai;
        this.limits = limits;
        this.properties = properties;
        this.client = builder.clone().baseUrl(ai.appBaseUrl()).filter((request, next) -> next.exchange(request)
                .map(response -> {
                    var consumed = new AtomicBoolean();
                    return response.mutate().body(body -> Flux.defer(() -> consumed.compareAndSet(false, true) ? body : Flux.empty())
                            .doOnDiscard(DataBuffer.class, DataBufferUtils::release)).build();
                })).build();
    }

    @Override
    public Mono<List<RetrievalClient.Citation>> retrieve(ExecutionKey key, String scopeDigest, List<UUID> historyIds, String token) {
        return Mono.defer(() -> {
            byte[] body;
            try {
                if (key == null || scopeDigest == null || !scopeDigest.matches("[0-9a-f]{64}") || historyIds == null
                        || historyIds.size() > 2 || historyIds.stream().distinct().count() != historyIds.size()) {
                    throw new IllegalArgumentException();
                }
                body = JSON.writeValueAsBytes(Map.of("execution", key, "scopeDigest", scopeDigest, "historyIds", historyIds,
                        "candidates", Math.min(200, Math.max(50, 4L * ai.retrieveTopK())), "topK", ai.retrieveTopK()));
            } catch (Exception invalid) {
                return Mono.error(new RetrievalFailure(RetrievalFailure.Kind.PROTOCOL));
            }
            var headers = RequestSignature.sign(properties.getSecret(), "kb-ai", "POST", PATH, body, token, Clock.systemUTC());
            return client.post().uri(PATH).contentType(MediaType.APPLICATION_JSON).headers(values -> {
                values.set("X-Service-Caller", headers.caller());
                values.set("X-Service-Timestamp", Long.toString(headers.timestamp()));
                values.set("X-Service-Nonce", headers.nonce());
                values.set("X-Service-Signature", headers.signature());
                if (token != null) {
                    values.set("satoken", token);
                }
            }).bodyValue(body).exchangeToMono(response -> read(response, key, scopeDigest));
        }).timeout(Duration.ofMillis(limits.timeoutMs())).onErrorMap(failure -> {
            if (failure instanceof RetrievalFailure || failure instanceof TopicContextChangedException
                    || failure instanceof AccountRevokedException) {
                return failure;
            }
            return new RetrievalFailure(failure instanceof TimeoutException ? RetrievalFailure.Kind.TIMEOUT
                    : failure instanceof DataBufferLimitException ? RetrievalFailure.Kind.PAYLOAD_LIMIT : RetrievalFailure.Kind.DEPENDENCY);
        });
    }

    private Mono<List<RetrievalClient.Citation>> read(ClientResponse response, ExecutionKey key, String digest) {
        int status = response.statusCode().value();
        if (status != 200) {
            response.bodyToFlux(DataBuffer.class).subscribe(new BaseSubscriber<>() {
                @Override
                protected void hookOnSubscribe(Subscription subscription) {
                    cancel();
                }

                @Override
                protected void hookOnNext(DataBuffer buffer) {
                    DataBufferUtils.release(buffer);
                }
            });
            if (AccountRevokedException.confirmed(status, response.headers().header(AccountRevokedException.HEADER))) {
                return Mono.error(new AccountRevokedException(status));
            }
            if (status == 409 && response.headers().header(TopicProtocol.ERROR_HEADER).equals(List.of(TopicProtocol.CONTEXT_CHANGED))) {
                return Mono.error(new TopicContextChangedException());
            }
            return Mono.error(new RetrievalFailure(RetrievalFailure.Kind.HTTP, status));
        }
        return DataBufferUtils.join(response.bodyToFlux(DataBuffer.class), limits.maxResponseBytes()).map(buffer -> {
            try {
                byte[] bytes = new byte[buffer.readableByteCount()];
                buffer.read(bytes);
                var result = JSON.readValue(bytes, TopicProtocol.Retrieval.class);
                if (result.conversationId() != key.conversationId() || !result.turnId().equals(key.turnId())
                        || !RequestSignature.constantEquals(result.scopeDigest(), digest)) {
                    throw new IllegalArgumentException();
                }
                return result.hits().stream().map(SignedTopicRetrievalClient::citation).toList();
            } catch (Exception invalid) {
                throw new RetrievalFailure(RetrievalFailure.Kind.PROTOCOL);
            } finally {
                DataBufferUtils.release(buffer);
            }
        }).switchIfEmpty(Mono.error(new RetrievalFailure(RetrievalFailure.Kind.PROTOCOL)));
    }

    private static RetrievalClient.Citation citation(TopicProtocol.Material material) {
        return new RetrievalClient.Citation(material.docId(), material.docTitle(), material.pageNo(), material.chunkId(), material.content(),
                material.versionId(), material.versionNo(), material.chunkIdx(), material.headingPath(), material.structureType(),
                material.sourceLineStart(), material.sourceLineEnd(), material.sourceCharStart(), material.sourceCharEnd(), material.sourceLocator(), false);
    }
}
