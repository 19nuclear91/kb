package com.zhishiku.kb.app.service.impl.topic;

import com.zhishiku.kb.app.conversation.model.ExecutionKey;
import com.zhishiku.kb.app.enums.topic.TopicError;
import com.zhishiku.kb.app.service.topic.TopicFailure;
import com.zhishiku.kb.common.api.ApiException;
import com.zhishiku.kb.common.conversation.SourceKey;
import com.zhishiku.kb.common.enums.topic.ConversationKind;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class TopicExecutionStagesTest {
    @Test
    void fullTransitiveDependencyLossExcludesWholePairButHistoryDisplayRetainsV1() {
        try (var f = new TopicExecutionFixture()) {
            var parent = f.parent("old question", Set.of(new SourceKey(11, 101), new SourceKey(12, 102)));
            var noResults = f.parent("empty", Set.of());
            var failed = f.parent("failed", Set.of(new SourceKey(13, 103)));
            failed.setStatus("FAILED");
            var invalid = f.parent("model without sources", Set.of());
            invalid.setAnswerKind("MODEL");
            var key = f.begin();
            assertThat(f.execution.prepareV2(7, key).history().stream().map(history -> history.id()))
                    .containsExactly(parent.getId(), noResults.getId());
            f.outside.add(new SourceKey(12, 102));
            assertThat(f.execution.prepareV2(7, key).history().stream().map(history -> history.id())).containsExactly(noResults.getId());
            assertThat(f.reads.turn(7, key.conversationId(), parent.getId()).answer()).isEqualTo("V1 answer");
            f.unreadable.add(new SourceKey(11, 101));
            assertThat(f.reads.turn(7, key.conversationId(), parent.getId()).visibility()).isEqualTo("BLOCKED");
        }
    }

    @Test
    void prepareThenChangedParentRejectsQueryAndCrossConversationFutureOrDuplicateIdsAreRejected() {
        try (var f = new TopicExecutionFixture()) {
            var parent = f.parent("past", Set.of(new SourceKey(11, 101)));
            var key = f.begin();
            String digest = f.request.scope().digest();
            assertThat(f.execution.topicQuery(7, key, digest, List.of(parent.getId()), 50, 8).question()).isEqualTo("past\ncurrent");
            for (var ids : List.of(List.of(UUID.randomUUID()), List.of(key.turnId()), List.of(parent.getId(), parent.getId()))) {
                assertThatThrownBy(() -> f.execution.topicQuery(7, key, digest, ids, 50, 8)).isInstanceOf(ApiException.class);
            }
            f.outside.add(new SourceKey(11, 101));
            changed(() -> f.execution.topicQuery(7, key, digest, List.of(parent.getId()), 50, 8));
            changed(() -> f.execution.topicQuery(7, key, "f".repeat(64), List.of(), 50, 8));
            var damaged = new ExecutionKey(key.conversationId(), key.turnId(), key.ownerUserId(), 0, 1, "wrong");
            assertThatThrownBy(() -> f.execution.topicQuery(7, damaged, digest, List.of(), 50, 8)).isInstanceOf(ApiException.class);
            verify(f.workspace.conversations, never()).insertSource(any());
        }
    }

    @Test
    void sealPreservesActuallyRetainedV1AndDispatchRefusesLaterScopeLossBeforeIntent() {
        try (var f = new TopicExecutionFixture()) {
            var dropped = f.parent("budget removed", Set.of(new SourceKey(90, 900)));
            var parent = f.parent("kept", Set.of(new SourceKey(11, 101)));
            var key = f.begin();
            var citation = f.material(12, 102, 1002);
            String digest = f.request.scope().digest();
            f.execution.sealV2(7, key, "MODEL", List.of(parent.getId()), List.of(citation), digest);
            assertThat(f.sources.get(key.turnId()).stream().map(source -> new SourceKey(source.getDocumentId(), source.getVersionId())))
                    .containsExactlyInAnyOrder(new SourceKey(11, 101), new SourceKey(12, 102));
            f.execution.sealV2(7, key, "MODEL", List.of(parent.getId()), List.of(citation), digest);
            f.execution.reserve(key, 1, UUID.randomUUID(), UUID.randomUUID(), 12000);
            f.outside.add(new SourceKey(12, 102));
            changed(() -> f.execution.sealV2(7, key, "MODEL", List.of(parent.getId()), List.of(citation), digest));
            changed(() -> f.execution.dispatch(key));
            assertThat(f.turns.get(key.turnId()).isModelDispatchIntent()).isFalse();
            f.outside.clear();
            f.execution.dispatch(key);
            assertThat(f.turns.get(key.turnId()).isModelDispatchIntent()).isTrue();
            assertThat(f.sources.get(key.turnId()).stream().map(source -> source.getVersionId())).contains(101L, 102L);
            assertThat(dropped.getAssistantText()).isEqualTo("V1 answer");
        }
    }

    @Test
    void forgedChunkDependencyFailureAndDeletionPreventNewSourceWritesAndUseOriginalSettlement() {
        try (var f = new TopicExecutionFixture()) {
            var key = f.begin();
            var material = List.of(f.material(11, 101, 1001));
            doReturn(0).when(f.workspace.resources).matchingChunks(any());
            changed(() -> f.execution.sealV2(7, key, "MODEL", List.of(), material, f.request.scope().digest()));
            verify(f.workspace.conversations, never()).insertSource(any());
            doThrow(new TopicFailure(TopicError.TOPIC_UNAVAILABLE)).when(f.workspace.access).eligible(any(), any(), any());
            assertThatThrownBy(() -> f.execution.sealV2(7, key, "MODEL", List.of(), material, f.request.scope().digest()))
                    .isInstanceOfSatisfying(TopicFailure.class, failure -> assertThat(failure.httpStatus()).isEqualTo(503));
            f.execution.reserve(key, 1, UUID.randomUUID(), UUID.randomUUID(), 12000);
            f.execution.delete(7, key.conversationId());
            assertThat(f.settlements.get(key.turnId()).getUsageStatus()).isEqualTo("NOT_INVOKED");
            assertThat(f.settlements.get(key.turnId()).getChargedTokens()).isZero();
            assertThatThrownBy(() -> f.execution.prepareV2(7, key)).isInstanceOfSatisfying(ApiException.class,
                    failure -> assertThat(failure.httpStatus()).isEqualTo(404));
        }
    }

    @Test
    void concurrentAdmissionHasOneExecutionAndReplayDoesNotRequireEnabledTopic() throws Exception {
        try (var f = new TopicExecutionFixture(); var workers = Executors.newFixedThreadPool(2)) {
            var a = workers.submit(() -> f.execution.beginV2(7, 1, f.conversation.getId(), "current", "same", 0L));
            var b = workers.submit(() -> f.execution.beginV2(7, 1, f.conversation.getId(), "current", "same", 0L));
            var results = List.of(a.get(5, TimeUnit.SECONDS), b.get(5, TimeUnit.SECONDS));
            assertThat(results.stream().filter(result -> result.turn().replayed())).hasSize(1);
            assertThat(f.turns).hasSize(1);
            f.workspace.properties.getTopic().setEnabled(false);
            assertThat(f.execution.checkV2(7, f.conversation.getId(), "current", "same", 0L).turn().replayed()).isTrue();
            assertThat(f.execution.beginV2(7, 1, f.conversation.getId(), "current", "same", 0L).turn().replayed()).isTrue();
            assertThatThrownBy(() -> f.execution.beginV2(7, 1, f.conversation.getId(), "new", "new", 1L))
                    .isInstanceOfSatisfying(TopicFailure.class, failure -> assertThat(failure.httpStatus()).isEqualTo(503));
        }
    }

    @Test
    void chatUsesExplicitKindAndNullDigestWithoutTopicDependencies() {
        try (var f = new TopicExecutionFixture()) {
            f.conversation.setKind(ConversationKind.CHAT);
            var check = f.execution.checkV2(7, f.conversation.getId(), "current", "r", 0L);
            assertThat(check.kind()).isEqualTo(ConversationKind.CHAT);
            assertThat(check.scopeDigest()).isNull();
            var key = f.begin();
            assertThat(f.execution.prepareV2(7, key).kind()).isEqualTo(ConversationKind.CHAT);
            f.execution.sealV2(7, key, "NO_RESULTS", List.of(), List.of(), null);
        }
    }

    private static void changed(Runnable action) {
        assertThatThrownBy(action::run).isInstanceOfSatisfying(TopicFailure.class,
                failure -> assertThat(failure.code()).isEqualTo(TopicError.TOPIC_CONTEXT_CHANGED));
    }
}
