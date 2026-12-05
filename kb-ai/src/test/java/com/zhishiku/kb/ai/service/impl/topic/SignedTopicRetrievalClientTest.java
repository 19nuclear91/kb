package com.zhishiku.kb.ai.service.impl.topic;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.zhishiku.kb.ai.chat.AiProperties;
import com.zhishiku.kb.ai.chat.RetrievalFailure;
import com.zhishiku.kb.ai.chat.RetrievalProperties;
import com.zhishiku.kb.ai.conversation.ExecutionKey;
import com.zhishiku.kb.ai.conversation.config.ConversationProperties;
import com.zhishiku.kb.ai.service.topic.TopicContextChangedException;
import com.zhishiku.kb.common.conversation.RequestSignature;
import com.zhishiku.kb.common.domain.dto.topic.TopicProtocol;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.codec.HttpMessageWriter;
import org.springframework.http.server.reactive.ServerHttpRequest;
import org.springframework.mock.http.client.reactive.MockClientHttpRequest;
import org.springframework.web.reactive.function.BodyInserter;
import org.springframework.web.reactive.function.client.ClientResponse;
import org.springframework.web.reactive.function.client.ExchangeStrategies;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

class SignedTopicRetrievalClientTest {
    private final ExecutionKey key = new ExecutionKey(Long.MAX_VALUE, UUID.randomUUID(), 7, 0, 1, "ticket");
    private final String digest = "a".repeat(64);

    @Test
    void signsActualIdentityAndBoundedQuerySelectionAndAcceptsCompleteEmptyResponse() {
        var properties = settings();
        var calls = new AtomicInteger();
        var client = client(WebClient.builder().exchangeFunction(request -> {
            calls.incrementAndGet();
            var target = new MockClientHttpRequest(request.method(), request.url());
            return request.body().insert(target, new BodyInserter.Context() {
                public List<HttpMessageWriter<?>> messageWriters() {
                    return ExchangeStrategies.withDefaults().messageWriters();
                }

                public Optional<ServerHttpRequest> serverRequest() {
                    return Optional.empty();
                }

                public Map<String, Object> hints() {
                    return Map.of();
                }
            }).then(Mono.defer(target::getBodyAsString)).map(body -> {
                assertThat(request.url().getPath()).isEqualTo("/internal/conversations/retrieve-topic-v1");
                assertThat(body).contains("9223372036854775807", "historyIds", "scopeDigest").doesNotContain("spaceIds", "documentIds", "query");
                var headers = request.headers();
                RequestSignature.verify(properties.getSecret(), "kb-ai", "POST", request.url().getPath(),
                        body.getBytes(StandardCharsets.UTF_8), "user-token", new RequestSignature.Headers(headers.getFirst("X-Service-Caller"),
                                Long.parseLong(headers.getFirst("X-Service-Timestamp")), headers.getFirst("X-Service-Nonce"),
                                headers.getFirst("X-Service-Signature")), Clock.systemUTC(), 60, 180, (caller, nonce, ttl) -> true);
                return response(valid());
            });
        }), RetrievalProperties.defaults());
        StepVerifier.create(client.retrieve(key, digest, List.of(), "user-token")).expectNext(List.of()).verifyComplete();
        assertThat(calls).hasValue(1);
    }

    @Test
    void rejectsOldArraysMissingBindingMalformedMaterialAndOversizedBodiesWithoutRetry() {
        for (String value : List.of("[]", valid().replace("TOPIC_RESEARCH_V1", "OLD"), valid().replace(digest, "b".repeat(64)),
                valid().replace("9223372036854775807", "9"), valid().replace("\"hits\":[]", "\"hits\":[{}]"), valid() + "{}")) {
            var calls = new AtomicInteger();
            var client = client(WebClient.builder().exchangeFunction(request -> {
                calls.incrementAndGet();
                return Mono.just(response(value));
            }), RetrievalProperties.defaults());
            StepVerifier.create(client.retrieve(key, digest, List.of(), "token"))
                    .expectErrorMatches(error -> error instanceof RetrievalFailure failure && failure.kind() == RetrievalFailure.Kind.PROTOCOL).verify();
            assertThat(calls).hasValue(1);
        }
        var limited = client(WebClient.builder().exchangeFunction(request -> Mono.just(response(valid()))), new RetrievalProperties(10000, 32));
        StepVerifier.create(limited.retrieve(key, digest, List.of(), "token"))
                .expectErrorMatches(error -> error instanceof RetrievalFailure failure && failure.kind() == RetrievalFailure.Kind.PAYLOAD_LIMIT).verify();
    }

    @Test
    void sixSecondSuccessIsAllowedAndTenSecondDeadlineCancelsTransport() {
        StepVerifier.withVirtualTime(() -> client(WebClient.builder().exchangeFunction(request ->
                        Mono.delay(Duration.ofSeconds(6)).map(ignored -> response(valid()))), RetrievalProperties.defaults())
                        .retrieve(key, digest, List.of(), "token"))
                .thenAwait(Duration.ofSeconds(6)).expectNext(List.of()).verifyComplete();
        var cancelled = new AtomicBoolean();
        StepVerifier.withVirtualTime(() -> client(WebClient.builder().exchangeFunction(request -> Mono.<ClientResponse>never()
                        .doOnCancel(() -> cancelled.set(true))), RetrievalProperties.defaults()).retrieve(key, digest, List.of(), "token"))
                .thenAwait(Duration.ofSeconds(10))
                .expectErrorMatches(error -> error instanceof RetrievalFailure failure && failure.kind() == RetrievalFailure.Kind.TIMEOUT).verify();
        assertThat(cancelled).isTrue();
        cancelled.set(false);
        StepVerifier.create(client(WebClient.builder().exchangeFunction(request -> Mono.<ClientResponse>never()
                        .doOnCancel(() -> cancelled.set(true))), RetrievalProperties.defaults()).retrieve(key, digest, List.of(), "token"))
                .thenCancel().verify();
        assertThat(cancelled).isTrue();
    }

    @Test
    void errorsNeverRequestRemoteBodyAndContextChangedHasFixedMeaning() {
        var requested = new AtomicBoolean();
        var response = ClientResponse.create(HttpStatus.CONFLICT).header(TopicProtocol.ERROR_HEADER, TopicProtocol.CONTEXT_CHANGED)
                .body(Flux.<org.springframework.core.io.buffer.DataBuffer>never().doOnRequest(count -> requested.set(true))).build();
        var client = client(WebClient.builder().exchangeFunction(request -> Mono.just(response)), RetrievalProperties.defaults());
        StepVerifier.create(client.retrieve(key, digest, List.of(), "token")).expectError(TopicContextChangedException.class).verify();
        assertThat(requested).isFalse();
    }

    private SignedTopicRetrievalClient client(WebClient.Builder builder, RetrievalProperties limits) {
        return new SignedTopicRetrievalClient(builder, new AiProperties("http://app.invalid", 5, 1000, 30), limits, settings());
    }

    private ConversationProperties settings() {
        var properties = new ConversationProperties();
        properties.setSecret("0123456789abcdef0123456789abcdef");
        return properties;
    }

    private String valid() {
        try {
            return new ObjectMapper().writeValueAsString(new TopicProtocol.Retrieval(TopicProtocol.VERSION, key.conversationId(), key.turnId(), digest, List.of()));
        } catch (Exception impossible) {
            throw new AssertionError(impossible);
        }
    }

    private ClientResponse response(String body) {
        return ClientResponse.create(HttpStatus.OK).header("Content-Type", "application/json").body(body).build();
    }
}
