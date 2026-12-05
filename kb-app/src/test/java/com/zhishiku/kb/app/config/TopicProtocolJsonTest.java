package com.zhishiku.kb.app.config;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.zhishiku.kb.common.domain.dto.topic.TopicProtocol;
import com.zhishiku.kb.common.enums.topic.ConversationKind;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class TopicProtocolJsonTest {
    @Test
    void roundTripPreservesLongMaxAndRejectsMissingOrCoercedIdentity() throws Exception {
        var json = TopicProtocolJson.mapper();
        var state = new TopicProtocol.State(TopicProtocol.VERSION, ConversationKind.TOPIC, Long.MAX_VALUE, "a".repeat(64), null);
        String value = json.writeValueAsString(state);
        assertThat(json.readValue(value, TopicProtocol.State.class)).isEqualTo(state);
        for (String invalid : List.of(value.replace("TOPIC_RESEARCH_V1", "OLD"),
                value.replace("\"TOPIC\"", "null"), value.replace("9223372036854775807", "1.5"),
                value.replace("9223372036854775807", "\"1\""), value.replace("\"kind\":\"TOPIC\",", ""),
                value.replace("\"turn\":null", "\"turn\":null,\"extra\":1"), value + " {}")) {
            assertThatThrownBy(() -> json.readValue(invalid, TopicProtocol.State.class)).isInstanceOf(JsonProcessingException.class);
        }
    }

    @Test
    void emptyRetrievalStillRequiresBoundScopeAndExecution() throws Exception {
        var json = TopicProtocolJson.mapper();
        var result = new TopicProtocol.Retrieval(TopicProtocol.VERSION, 1, UUID.randomUUID(), "b".repeat(64), List.of());
        assertThat(json.readValue(json.writeValueAsBytes(result), TopicProtocol.Retrieval.class)).isEqualTo(result);
        assertThatThrownBy(() -> new TopicProtocol.Retrieval(TopicProtocol.VERSION, 1, result.turnId(), null, List.of()))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new TopicProtocol.State(TopicProtocol.VERSION, ConversationKind.CHAT, 1, "b".repeat(64), null))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
