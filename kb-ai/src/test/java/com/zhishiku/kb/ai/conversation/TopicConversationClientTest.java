package com.zhishiku.kb.ai.conversation;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.zhishiku.kb.ai.chat.AiProperties;
import com.zhishiku.kb.ai.conversation.config.ConversationProperties;
import com.zhishiku.kb.common.domain.dto.topic.TopicProtocol;
import com.zhishiku.kb.common.enums.topic.ConversationKind;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.web.reactive.function.client.ClientResponse;
import org.springframework.web.reactive.function.client.WebClient;
import org.springframework.web.server.ResponseStatusException;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class TopicConversationClientTest {
    @Test
    void strictVersionedCheckBindsExactIdAndNeverRetriesOldOperation() throws Exception {
        var json = new ObjectMapper();
        String valid = json.writeValueAsString(new TopicProtocol.State(TopicProtocol.VERSION, ConversationKind.TOPIC, Long.MAX_VALUE, "a".repeat(64), null));
        for (String body : List.of(valid, "{\"replayed\":false}", valid.replace("TOPIC_RESEARCH_V1", "OLD"),
                valid.replace("\"kind\":\"TOPIC\",", ""), valid.replace("9223372036854775807", "1.5"),
                valid.replace("9223372036854775807", "9"), valid.replace("\"turn\":null", "\"turn\":null,\"turn\":null"))) {
            var paths = new ArrayList<String>();
            var settings = new ConversationProperties();
            settings.setSecret("0123456789abcdef0123456789abcdef");
            var client = new ConversationAppClient(WebClient.builder().exchangeFunction(request -> {
                paths.add(request.url().getPath());
                return Mono.just(ClientResponse.create(HttpStatus.OK).header("Content-Type", "application/json").body(body).build());
            }), new AiProperties("http://app.invalid", 5, 1000, 30), settings, json);
            var verifier = StepVerifier.create(client.check(Long.MAX_VALUE, "question", "request", 0, "token"));
            if (body.equals(valid)) {
                verifier.assertNext(result -> {
                    assertThat(result.kind()).isEqualTo(ConversationKind.TOPIC);
                    assertThat(result.conversationId()).isEqualTo(Long.MAX_VALUE);
                    assertThat(result.replayed()).isFalse();
                }).verifyComplete();
            } else {
                verifier.expectError(ResponseStatusException.class).verify();
            }
            assertThat(paths).containsExactly("/internal/conversations/check-v2");
        }
    }
}
