package com.zhishiku.kb.app.service.impl.topic;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.zhishiku.kb.app.auth.service.ConversationSessionService;
import com.zhishiku.kb.app.auth.service.EpochSessionService;
import com.zhishiku.kb.app.conversation.service.InternalConversationService;
import com.zhishiku.kb.app.conversation.service.InternalRequestAuthenticator;
import com.zhishiku.kb.app.search.service.SearchService;
import com.zhishiku.kb.common.api.ApiException;
import com.zhishiku.kb.common.conversation.RequestSignature;
import com.zhishiku.kb.common.domain.dto.topic.TopicProtocol;
import com.zhishiku.kb.common.enums.topic.ConversationKind;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.util.HashSet;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class TopicInternalProtocolTest {
    @Test
    void realSignatureNonceAndSessionGatePrecedeVersionedAdmission() throws Exception {
        try (var f = new TopicExecutionFixture()) {
            var seen = new HashSet<String>();
            f.workspace.properties.setSecret("0123456789abcdef0123456789abcdef");
            var clock = Clock.systemUTC();
            var auth = new InternalRequestAuthenticator(f.workspace.properties, (caller, nonce, ttl) -> seen.add(caller + nonce), clock);
            var sessions = mock(ConversationSessionService.class);
            when(sessions.session("token")).thenReturn(new EpochSessionService.Session(7, 1, EpochSessionService.Method.LOCAL, false));
            var search = mock(SearchService.class);
            var json = new ObjectMapper();
            var service = new InternalConversationService(auth, sessions, f.reads, f.execution, json, search);
            String path = "/internal/conversations/begin-v2";
            byte[] body = json.writeValueAsBytes(Map.of("conversationId", f.conversation.getId(), "question", "current",
                    "requestId", "r", "expectedLastTurnSeq", 0));
            status(() -> service.invoke("begin-v2", "POST", path, body, "token", null), 403);
            verifyNoInteractions(sessions);
            var signature = RequestSignature.sign(f.workspace.properties.getSecret(), "kb-ai", "POST", path, body, "token", clock);
            status(() -> service.invoke("begin-v2", "POST", path, "{}".getBytes(StandardCharsets.UTF_8), "token", signature), 403);
            var result = (TopicProtocol.State) service.invoke("begin-v2", "POST", path, body, "token", signature);
            assertThat(result.kind()).isEqualTo(ConversationKind.TOPIC);
            assertThat(result.turn().execution().authEpoch()).isEqualTo(1);
            status(() -> service.invoke("begin-v2", "POST", path, body, "token", signature), 403);
            byte[] unknown = new String(body, StandardCharsets.UTF_8).replace("{", "{\"spaceIds\":[1],").getBytes(StandardCharsets.UTF_8);
            var wrongFields = RequestSignature.sign(f.workspace.properties.getSecret(), "kb-ai", "POST", path, unknown, "token", clock);
            status(() -> service.invoke("begin-v2", "POST", path, unknown, "token", wrongFields), 400);
            String preparePath = "/internal/conversations/prepare-v2";
            byte[] key = json.writeValueAsBytes(Map.of("execution", result.turn().execution()));
            when(sessions.session("token")).thenReturn(new EpochSessionService.Session(7, 2, EpochSessionService.Method.LOCAL, false));
            var revoked = RequestSignature.sign(f.workspace.properties.getSecret(), "kb-ai", "POST", preparePath, key, "token", clock);
            status(() -> service.invoke("prepare-v2", "POST", preparePath, key, "token", revoked), 404);
            verifyNoInteractions(search);
        }
    }

    private static void status(Runnable action, int status) {
        assertThatThrownBy(action::run).isInstanceOfSatisfying(ApiException.class,
                failure -> assertThat(failure.httpStatus()).isEqualTo(status));
    }
}
