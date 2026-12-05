package com.zhishiku.kb.app.service.impl.topic;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.zhishiku.kb.app.conversation.model.ExecutionKey;
import com.zhishiku.kb.app.conversation.model.SettlementRow;
import com.zhishiku.kb.app.conversation.model.TurnRow;
import com.zhishiku.kb.app.conversation.service.ConversationService;
import com.zhishiku.kb.app.conversation.service.TurnExecutionService;
import com.zhishiku.kb.app.domain.req.topic.TopicRequests;
import com.zhishiku.kb.app.document.service.DocumentVersionAccessService;
import com.zhishiku.kb.common.api.ApiException;
import com.zhishiku.kb.common.conversation.RequestSignature;
import com.zhishiku.kb.common.enums.topic.ConversationKind;
import com.zhishiku.kb.common.enums.topic.TopicScopeType;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class TopicDeletionTest {
    @Test
    void competingDeleteAndReplayLeaveOnlyTopicTombstoneAndPendingUsageAndRejectLateWrites() throws Exception {
        try (var f = new TopicWorkspaceFixture(); var workers = Executors.newFixedThreadPool(2)) {
            var request = new TopicRequests.Create("研究", "r", TopicScopeType.SPACES, List.of("1"), null);
            long id = Long.parseLong(f.service.create(7, request).conversationId());
            var row = f.rows.get("7:r");
            var turn = new TurnRow();
            turn.setId(UUID.randomUUID());
            turn.setConversationId(id);
            turn.setStatus("RUNNING");
            turn.setModelDispatchIntent(true);
            row.setActiveTurnId(turn.getId());
            var settlement = new SettlementRow();
            settlement.setTurnId(turn.getId());
            settlement.setLeaseId(UUID.randomUUID());
            settlement.setEventId(UUID.randomUUID());
            settlement.setUserId(7);
            settlement.setDepartmentId(1);
            settlement.setReservedTokens(12000);
            settlement.setState("RESERVED");
            when(f.conversations.lockTurn(turn.getId())).thenReturn(turn);
            when(f.conversations.settlement(turn.getId())).thenReturn(settlement);
            when(f.conversations.updateTurn(any())).thenReturn(1);
            when(f.conversations.updateSettlement(any())).thenReturn(1);
            var documents = mock(DocumentVersionAccessService.class);
            var reads = new ConversationService(f.conversations, f.identity, documents, f.properties);
            var execution = f.proxy(new TurnExecutionService(f.conversations, reads, f.identity, documents,
                    f.properties, new ObjectMapper(), Clock.systemUTC(), f.topics, null));
            f.properties.getTopic().setEnabled(false);
            var deletion = workers.submit(() -> execution.delete(7, id));
            var replay = workers.submit(() -> {
                try {
                    return f.service.create(7, request).replayed() ? 200 : 201;
                } catch (ApiException failure) {
                    return failure.httpStatus();
                }
            });
            deletion.get(5, TimeUnit.SECONDS);
            assertThat(replay.get(5, TimeUnit.SECONDS)).isIn(200, 404);
            execution.delete(7, id);
            assertThat(row.getKind()).isEqualTo(ConversationKind.TOPIC);
            assertThat(row.getTitle()).isNull();
            assertThat(row.getDeletedAt()).isNotNull();
            assertThat(row.getExecutionEpoch()).isEqualTo(1);
            assertThat(f.headers).isEmpty();
            assertThat(f.members).isEmpty();
            assertThat(turn.getStatus()).isEqualTo("CANCELLED");
            assertThat(settlement.getState()).isEqualTo("PENDING");
            assertThat(settlement.getUsageStatus()).isEqualTo("UNKNOWN");
            assertThat(settlement.getChargedTokens()).isEqualTo(12000);
            var order = inOrder(f.conversations, f.topics);
            order.verify(f.conversations).clearCitations(id);
            order.verify(f.conversations).clearSources(id);
            order.verify(f.conversations).scrubTurns(id);
            order.verify(f.conversations).updateConversation(row);
            order.verify(f.topics).delete(id);
            var key = new ExecutionKey(id, turn.getId(), 7, 0, 1, "ticket");
            for (Runnable late : List.<Runnable>of(() -> execution.append(key, 1, "late"), () -> execution.dispatch(key),
                    () -> execution.renew(key), () -> reads.prepareContext(7, id), () -> f.service.create(7, request))) {
                assertThatThrownBy(late::run).isInstanceOfSatisfying(ApiException.class,
                        failure -> assertThat(failure.httpStatus()).isEqualTo(404));
            }
        }
    }

    @Test
    void oldOperationsRejectTopicBeforeTurnAcceptanceOrRetrieval() {
        try (var f = new TopicWorkspaceFixture()) {
            long id = Long.parseLong(f.service.create(7,
                    new TopicRequests.Create("研究", "r", TopicScopeType.SPACES, List.of("1"), null)).conversationId());
            var documents = mock(DocumentVersionAccessService.class);
            var reads = new ConversationService(f.conversations, f.identity, documents, f.properties);
            var execution = new TurnExecutionService(f.conversations, reads, f.identity, documents, f.properties,
                    new ObjectMapper(), Clock.systemUTC(), f.topics, null);
            var key = new ExecutionKey(id, UUID.randomUUID(), 7, 0, 1, "ticket");
            for (Runnable operation : List.<Runnable>of(() -> execution.check(7, id, "问题", "r", 0L),
                    () -> execution.begin(7, 1, id, "问题", "r", 0L), () -> reads.prepareContext(7, id),
                    () -> execution.seal(7, key, "NO_RESULTS", List.of(), List.of()))) {
                assertThatThrownBy(operation::run).isInstanceOfSatisfying(ApiException.class,
                        failure -> assertThat(failure.httpStatus()).isEqualTo(503));
            }
            verify(f.conversations, never()).insertTurn(any());
            verify(documents, never()).visible(any(), any());
        }
    }
}
