package com.zhishiku.kb.ai.conversation;

import com.zhishiku.kb.ai.auth.PermitFixtures;
import com.zhishiku.kb.ai.chat.AiProperties;
import com.zhishiku.kb.ai.chat.RetrievalClient;
import com.zhishiku.kb.ai.chat.RetrievalFailure;
import com.zhishiku.kb.ai.service.topic.TopicContextChangedException;
import com.zhishiku.kb.ai.service.topic.TopicRetrievalClient;
import com.zhishiku.kb.common.conversation.SourceKey;
import com.zhishiku.kb.common.enums.topic.ConversationKind;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.web.server.ResponseStatusException;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class TopicMultiTurnChatServiceTest {
    private static final String DIGEST = "a".repeat(64);

    @Test
    void topicRetrievalUsesOnlyServerHistoryIdsAndBudgetRetainedSourcesAreSealed() {
        var f = new MultiTurnChatServiceTest();
        var topic = mock(TopicRetrievalClient.class);
        var service = service(f, topic);
        var history = new HistoryTurn(UUID.randomUUID(), 1, "past", "old".repeat(1000), List.of(new SourceKey(11, 101)));
        when(f.app.prepare(f.key, ConversationKind.TOPIC, DIGEST, "token")).thenReturn(Mono.just(List.of(history)));
        f.properties.setMaxContextCodepoints(150);
        var material = material();
        when(topic.retrieve(f.key, DIGEST, List.of(history.id()), "token")).thenReturn(Mono.just(List.of(material)));
        var output = service.stream(service.prepare(9, "question😀", "request", 0, "token", "1").block())
                .collectList().block(Duration.ofSeconds(3));
        assertThat(output.getLast().event()).isEqualTo("done");
        assertThat(f.input.messages()).containsExactly(new MultiTurnModel.Message("user", "question😀"));
        assertThat(f.input.materials()).containsExactly(material);
        verify(f.app).seal(f.key, "MODEL", List.of(), List.of(material), "token", DIGEST);
        verify(f.retrieval, never()).retrieve(anyString(), anyString());
        assertThat(f.subscriptions).hasValue(1);
    }

    @Test
    void missingUnknownHeaderAndDisabledFeatureRejectBeforeBeginButMatchingReplayStillWorks() {
        var f = new MultiTurnChatServiceTest();
        var topic = mock(TopicRetrievalClient.class);
        var service = service(f, topic);
        var controller = new MultiTurnChatController(service, f.properties);
        var request = new MultiTurnControllerTest().request();
        for (String version : new String[]{null, "", "2", "1,1"}) {
            StepVerifier.create(controller.turn(9, request, "token", null, version))
                    .expectErrorMatches(error -> error instanceof ResponseStatusException status && status.getStatusCode().value() == 503).verify();
        }
        f.properties.getTopic().setEnabled(false);
        StepVerifier.create(controller.turn(9, request, "token", null, "1")).expectError(ResponseStatusException.class).verify();
        verify(f.app, never()).begin(anyLong(), anyString(), anyString(), anyLong(), anyString());
        verify(f.quota, never()).acquire(anyString(), anyInt());
        when(f.app.check(anyLong(), anyString(), anyString(), anyLong(), anyString())).thenReturn(Mono.just(
                new BeginResult(9, f.key.turnId(), 1, "FAILED", true, null, ConversationKind.TOPIC, DIGEST)));
        assertThat(controller.turn(9, request, "token", null, null).block().getBody()).isInstanceOf(TurnReplay.class);
        verify(topic, never()).retrieve(any(), any(), any(), any());
    }

    @Test
    void kindChangeIsProtocolFailureAndCannotReachRetrieval() {
        var f = new MultiTurnChatServiceTest();
        var topic = mock(TopicRetrievalClient.class);
        var service = service(f, topic);
        when(f.app.begin(anyLong(), anyString(), anyString(), anyLong(), anyString())).thenReturn(Mono.just(f.begin));
        StepVerifier.create(service.prepare(9, "question", "request", 0, "token", "1"))
                .expectErrorMatches(error -> error instanceof ResponseStatusException status && status.getStatusCode().value() == 503).verify();
        verify(topic, never()).retrieve(any(), any(), any(), any());
        verify(f.quota, never()).acquire(anyString(), anyInt());
        assertThat(f.subscriptions).hasValue(0);
    }

    @Test
    void contextChangedAndRetrievalFailuresFinishWithoutModelAndNeverBecomeNoResults() {
        for (RuntimeException error : List.of(new TopicContextChangedException(), new RetrievalFailure(RetrievalFailure.Kind.TIMEOUT))) {
            var f = new MultiTurnChatServiceTest();
            var topic = mock(TopicRetrievalClient.class);
            var service = service(f, topic);
            when(topic.retrieve(any(), any(), any(), any())).thenReturn(Mono.error(error));
            var output = service.stream(service.prepare(9, "question", "request", 0, "token", "1").block())
                    .collectList().block(Duration.ofSeconds(3));
            assertThat(output.getLast().event()).isEqualTo("error");
            assertThat(((Map<?, ?>) output.getLast().data()).get("code")).isEqualTo(error instanceof TopicContextChangedException
                    ? TopicContextChangedException.CODE : RetrievalFailure.CODE);
            assertThat(f.order).contains("finish:FAILED", "settle");
            verify(f.settlement).settle(org.mockito.ArgumentMatchers.argThat(intent -> intent.chargedTokens() == 0 && "NOT_INVOKED".equals(intent.usageStatus())));
            assertThat(f.subscriptions).hasValue(0);
            verify(f.app, never()).seal(any(), anyString(), any(), any(), anyString(), anyString());
        }
    }

    @Test
    void alreadyDispatchedFailureUsesUnknownUsageAndNoSuccessfulDone() {
        var f = new MultiTurnChatServiceTest();
        var topic = mock(TopicRetrievalClient.class);
        var service = service(f, topic);
        when(topic.retrieve(any(), any(), any(), any())).thenReturn(Mono.just(List.of(material())));
        f.events = Flux.error(new IllegalStateException("private"));
        var output = service.stream(service.prepare(9, "question", "request", 0, "token", "1").block())
                .collectList().block(Duration.ofSeconds(3));
        assertThat(output.stream().map(event -> event.event())).doesNotContain("done");
        verify(f.settlement).settle(org.mockito.ArgumentMatchers.argThat(intent -> intent.chargedTokens() == 12000 && "UNKNOWN".equals(intent.usageStatus())));
        assertThat(f.subscriptions).hasValue(1);
    }

    private MultiTurnChatService service(MultiTurnChatServiceTest f, TopicRetrievalClient topic) {
        f.properties.getTopic().setEnabled(true);
        when(f.app.check(anyLong(), anyString(), anyString(), anyLong(), anyString())).thenReturn(Mono.just(
                new BeginResult(9, null, 0, null, false, null, ConversationKind.TOPIC, DIGEST)));
        when(f.app.begin(anyLong(), anyString(), anyString(), anyLong(), anyString())).thenReturn(Mono.just(
                new BeginResult(9, f.key.turnId(), 1, "RUNNING", false, f.key, ConversationKind.TOPIC, DIGEST)));
        when(f.app.prepare(f.key, ConversationKind.TOPIC, DIGEST, "token")).thenReturn(Mono.just(List.of()));
        when(f.app.seal(any(), anyString(), any(), any(), anyString(), eq(DIGEST))).thenReturn(Mono.empty());
        var beans = new StaticListableBeanFactory();
        beans.addBean("model", f.activeModel);
        var service = new MultiTurnChatService(f.app, f.retrieval, f.quota, f.settlement, f.properties,
                new AiProperties("http://app.invalid", 5, 10000, 60), beans.getBeanProvider(MultiTurnModel.class), topic);
        service.setOutputPermits(PermitFixtures.healthy());
        return service;
    }

    private RetrievalClient.Citation material() {
        return new RetrievalClient.Citation(12, "title", null, 1002, "材料😀", 102L, 1, 0,
                null, null, null, null, null, null, null, false);
    }
}
