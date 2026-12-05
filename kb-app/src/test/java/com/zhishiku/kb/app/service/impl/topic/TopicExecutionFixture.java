package com.zhishiku.kb.app.service.impl.topic;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.zhishiku.kb.app.conversation.model.CitationView;
import com.zhishiku.kb.app.conversation.model.ConversationRow;
import com.zhishiku.kb.app.conversation.model.ExecutionKey;
import com.zhishiku.kb.app.conversation.model.SettlementRow;
import com.zhishiku.kb.app.conversation.model.SourceRow;
import com.zhishiku.kb.app.conversation.model.TurnRow;
import com.zhishiku.kb.app.conversation.service.ConversationService;
import com.zhishiku.kb.app.conversation.service.TurnExecutionService;
import com.zhishiku.kb.app.domain.req.topic.TopicRequests;
import com.zhishiku.kb.app.document.service.DocumentVersionAccessService;
import com.zhishiku.kb.common.conversation.SourceDeclaration;
import com.zhishiku.kb.common.conversation.SourceKey;
import com.zhishiku.kb.common.enums.topic.TopicScopeType;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** 固定时钟、当前资格集合与内存轮次，用于验证阶段变化的编排。 */
final class TopicExecutionFixture implements AutoCloseable {
    final TopicWorkspaceFixture workspace = new TopicWorkspaceFixture();
    final DocumentVersionAccessService documents = mock(DocumentVersionAccessService.class);
    final ConversationService reads;
    final TurnExecutionService execution;
    final ConversationRow conversation;
    final TopicRequests.Create request = new TopicRequests.Create("研究", "r", TopicScopeType.SPACES, List.of("1", "2"), null);
    final Map<UUID, TurnRow> turns = new HashMap<>();
    final Map<UUID, List<SourceRow>> sources = new HashMap<>();
    final Map<UUID, SettlementRow> settlements = new HashMap<>();
    final List<TurnRow> history = new ArrayList<>();
    final Set<SourceKey> outside = new HashSet<>();
    final Set<SourceKey> unreadable = new HashSet<>();

    TopicExecutionFixture() {
        workspace.service.create(7, request);
        conversation = workspace.rows.get("7:r");
        when(workspace.scopes.load(conversation)).thenReturn(request.scope());
        when(documents.visible(any(), any())).thenAnswer(call -> {
            Set<SourceKey> values = call.getArgument(1);
            return values.stream().filter(source -> !unreadable.contains(source)).collect(java.util.stream.Collectors.toSet());
        });
        when(workspace.access.eligible(any(), any(), any())).thenAnswer(call -> {
            Set<SourceKey> values = call.getArgument(2);
            return values.stream().filter(source -> !unreadable.contains(source) && !outside.contains(source))
                    .collect(java.util.stream.Collectors.toSet());
        });
        when(workspace.conversations.request(anyLong(), anyString())).thenAnswer(call -> turns.values().stream()
                .filter(turn -> turn.getRequestId().equals(call.getArgument(1))).findFirst().orElse(null));
        when(workspace.conversations.insertTurn(any())).thenAnswer(call -> {
            TurnRow turn = call.getArgument(0);
            turns.put(turn.getId(), turn);
            return 1;
        });
        when(workspace.conversations.turn(any())).thenAnswer(call -> turns.get(call.getArgument(0)));
        when(workspace.conversations.lockTurn(any())).thenAnswer(call -> turns.get(call.getArgument(0)));
        when(workspace.conversations.history(anyLong(), anyInt())).thenAnswer(call -> List.copyOf(history));
        when(workspace.conversations.sources(any())).thenAnswer(call -> sources.getOrDefault(call.getArgument(0), List.of()));
        when(workspace.conversations.insertSource(any())).thenAnswer(call -> {
            SourceRow source = call.getArgument(0);
            sources.computeIfAbsent(source.getTurnId(), ignored -> new ArrayList<>()).add(source);
            return 1;
        });
        when(workspace.conversations.insertCitation(any())).thenReturn(1);
        when(workspace.resources.matchingChunks(any())).thenAnswer(call -> ((List<?>) call.getArgument(0)).size());
        when(workspace.conversations.updateTurn(any())).thenReturn(1);
        when(workspace.conversations.insertSettlement(any())).thenAnswer(call -> {
            SettlementRow row = call.getArgument(0);
            settlements.put(row.getTurnId(), row);
            return 1;
        });
        when(workspace.conversations.settlement(any())).thenAnswer(call -> settlements.get(call.getArgument(0)));
        when(workspace.conversations.updateSettlement(any())).thenReturn(1);
        var clock = Clock.fixed(Instant.parse("2026-12-05T12:00:00Z"), ZoneOffset.UTC);
        reads = new ConversationService(workspace.conversations, workspace.identity, documents, workspace.properties, clock);
        execution = workspace.proxy(new TurnExecutionService(workspace.conversations, reads, workspace.identity, documents,
                workspace.properties, new ObjectMapper(), clock, workspace.topics, null, workspace.scopes, workspace.access, workspace.resources));
    }

    ExecutionKey begin() {
        var result = execution.beginV2(7, 1, conversation.getId(), "current", "turn-request", conversation.getLastTurnSeq());
        var value = result.turn().execution();
        return new ExecutionKey(value.conversationId(), value.turnId(), value.ownerUserId(), value.executionEpoch(), value.authEpoch(), value.ticket());
    }

    TurnRow parent(String question, Set<SourceKey> dependencies) {
        var row = new TurnRow();
        row.setId(UUID.randomUUID());
        row.setConversationId(conversation.getId());
        row.setRequestId(row.getId().toString());
        row.setTurnSeq(history.size() + 1L);
        row.setQuestion(question);
        row.setAssistantText(dependencies.isEmpty() ? ConversationService.NO_RESULTS : "V1 answer");
        row.setStatus("COMPLETED");
        row.setAnswerKind(dependencies.isEmpty() ? "NO_RESULTS" : "MODEL");
        row.setSourceSealed(true);
        row.setExpectedSourceCount(dependencies.size());
        row.setSourceDigest(SourceDeclaration.digest(dependencies));
        var records = new ArrayList<SourceRow>();
        for (var dependency : dependencies) {
            var source = new SourceRow();
            source.setTurnId(row.getId());
            source.setDocumentId(dependency.documentId());
            source.setVersionId(dependency.versionId());
            records.add(source);
        }
        sources.put(row.getId(), records);
        history.add(row);
        turns.put(row.getId(), row);
        conversation.setLastTurnSeq(row.getTurnSeq());
        return row;
    }

    CitationView material(long document, long version, long chunk) {
        return new CitationView(document, version, chunk, "title", 1, null, null, null, null, null, null, null, null, false);
    }

    @Override
    public void close() {
        workspace.close();
    }
}
