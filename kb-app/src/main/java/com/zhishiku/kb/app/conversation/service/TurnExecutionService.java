package com.zhishiku.kb.app.conversation.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.zhishiku.kb.app.aiusage.service.AiMultiObservation;
import com.zhishiku.kb.app.auth.service.ConversationIdentityGate;
import com.zhishiku.kb.app.conversation.mapper.ConversationMapper;
import com.zhishiku.kb.app.conversation.model.BatchRow;
import com.zhishiku.kb.app.conversation.model.BeginResult;
import com.zhishiku.kb.app.conversation.model.CitationRow;
import com.zhishiku.kb.app.conversation.model.CitationView;
import com.zhishiku.kb.app.conversation.model.ConversationRow;
import com.zhishiku.kb.app.conversation.model.ExecutionKey;
import com.zhishiku.kb.app.conversation.model.SettlementRow;
import com.zhishiku.kb.app.conversation.model.SourceRow;
import com.zhishiku.kb.app.conversation.model.TurnRow;
import com.zhishiku.kb.app.document.service.DocumentVersionAccessService;
import com.zhishiku.kb.common.api.ApiException;
import com.zhishiku.kb.common.conversation.RequestSignature;
import com.zhishiku.kb.common.conversation.SourceDeclaration;
import com.zhishiku.kb.common.conversation.SourceKey;
import com.zhishiku.kb.common.conversation.UsageSettlement;
import com.zhishiku.kb.app.mapper.topic.TopicMapper;
import com.zhishiku.kb.app.enums.topic.TopicError;
import com.zhishiku.kb.app.service.topic.TopicFailure;
import com.zhishiku.kb.common.enums.topic.ConversationKind;
import com.zhishiku.kb.app.auth.service.PermissionService;
import com.zhishiku.kb.app.domain.dto.topic.TopicRetrievalQuery;
import com.zhishiku.kb.app.domain.dto.topic.TopicSearchScope;
import com.zhishiku.kb.app.mapper.topic.TopicResourceMapper;
import com.zhishiku.kb.app.service.topic.TopicAccessService;
import com.zhishiku.kb.app.service.topic.TopicScopeService;
import com.zhishiku.kb.common.domain.dto.topic.TopicProtocol;
import com.zhishiku.kb.common.domain.dto.topic.TopicScope;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.dao.DataAccessException;

import java.security.SecureRandom;
import java.time.Clock;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/**
 * 短事务轮次状态机；事务内只访问本地存储和权限事实。
 */
@Service
@ConditionalOnProperty(prefix = "kb.conversation", name = "enabled", havingValue = "true")
public class TurnExecutionService {
    private final ConversationMapper mapper;
    private final ConversationService conversations;
    private final ConversationIdentityGate identity;
    private final DocumentVersionAccessService documents;
    private final ConversationProperties properties;
    private final ObjectMapper json;
    private final Clock clock;
    private final SecureRandom random = new SecureRandom();
    private final AiMultiObservation observation;
    private final TopicMapper topics;
    private final TopicScopeService topicScopes;
    private final TopicAccessService topicAccess;
    private final TopicResourceMapper topicResources;

    @Autowired
    public TurnExecutionService(ConversationMapper mapper, ConversationService conversations,
                                ConversationIdentityGate identity, DocumentVersionAccessService documents,
                                ConversationProperties properties, ObjectMapper json, TopicMapper topics,
                                AiMultiObservation observation, TopicScopeService topicScopes,
                                TopicAccessService topicAccess, TopicResourceMapper topicResources) {
        this(mapper, conversations, identity, documents, properties, json, Clock.systemUTC(), topics, observation,
                topicScopes, topicAccess, topicResources);
    }

    public TurnExecutionService(ConversationMapper mapper, ConversationService conversations,
                                ConversationIdentityGate identity, DocumentVersionAccessService documents,
                                ConversationProperties properties, ObjectMapper json) {
        this(mapper, conversations, identity, documents, properties, json, Clock.systemUTC(), null, null);
    }

    public TurnExecutionService(ConversationMapper mapper, ConversationService conversations,
                                ConversationIdentityGate identity, DocumentVersionAccessService documents,
                                ConversationProperties properties, ObjectMapper json, Clock clock) {
        this(mapper, conversations, identity, documents, properties, json, clock, null, null);
    }

    public TurnExecutionService(ConversationMapper mapper, ConversationService conversations,
                                ConversationIdentityGate identity, DocumentVersionAccessService documents,
                                ConversationProperties properties, ObjectMapper json, Clock clock,
                                TopicMapper topics, AiMultiObservation observation) {
        this(mapper, conversations, identity, documents, properties, json, clock, topics, observation, null, null, null);
    }

    public TurnExecutionService(ConversationMapper mapper, ConversationService conversations,
                                ConversationIdentityGate identity, DocumentVersionAccessService documents,
                                ConversationProperties properties, ObjectMapper json, Clock clock,
                                TopicMapper topics, AiMultiObservation observation, TopicScopeService topicScopes,
                                TopicAccessService topicAccess, TopicResourceMapper topicResources) {
        this.mapper = mapper;
        this.conversations = conversations;
        this.identity = identity;
        this.documents = documents;
        this.properties = properties;
        this.json = json;
        this.clock = clock;
        this.topics = topics;
        this.observation = observation;
        this.topicScopes = topicScopes;
        this.topicAccess = topicAccess;
        this.topicResources = topicResources;
    }

    public BeginResult check(long user, long conversation, String question, String requestId, Long expected) {
        identity.require(user);
        validateQuestion(question, expected);
        var row = conversations.owned(user, conversation, false);
        ConversationService.requireChat(row);
        var existing = mapper.request(conversation, ConversationService.requestId(requestId, null));
        return existing == null ? null : replay(existing, binding(question, expected));
    }

    @Transactional(timeout = 5)
    public BeginResult begin(long user, long authEpoch, long conversation, String question, String requestId, Long expected) {
        return beginInternal(user, authEpoch, conversation, question, requestId, expected, false);
    }

    @Transactional(readOnly = true, timeout = 5)
    public TopicProtocol.State checkV2(long user, long conversation, String question, String requestId, Long expected) {
        identity.require(user);
        validateQuestion(question, expected);
        var row = conversations.owned(user, conversation, false);
        var existing = mapper.request(conversation, ConversationService.requestId(requestId, null));
        return protocolState(row, existing == null ? null : replay(existing, binding(question, expected)));
    }

    @Transactional(timeout = 5)
    public TopicProtocol.State beginV2(long user, long authEpoch, long conversation, String question, String requestId, Long expected) {
        var result = beginInternal(user, authEpoch, conversation, question, requestId, expected, true);
        return protocolState(conversations.owned(user, conversation, false), result);
    }

    private BeginResult beginInternal(long user, long authEpoch, long conversation, String question, String requestId,
                                      Long expected, boolean versioned) {
        if (authEpoch < 1) {
            throw ConversationService.invalid();
        }
        identity.requireEpoch(user, authEpoch);
        validateQuestion(question, expected);
        String request = ConversationService.requestId(requestId, null);
        var row = conversations.owned(user, conversation, true);
        if (!versioned) {
            ConversationService.requireChat(row);
        }
        var existing = mapper.request(conversation, request);
        if (existing != null) return replay(existing, binding(question, expected));
        var topic = topicScope(row);
        if (topic != null && !properties.getTopic().isEnabled()) {
            throw new TopicFailure(TopicError.TOPIC_UNAVAILABLE);
        }
        if (row.getActiveTurnId() != null || row.getLastTurnSeq() != expected || expected == Long.MAX_VALUE)
            throw ConversationService.conflict();
        byte[] bytes = new byte[32];
        random.nextBytes(bytes);
        String ticket = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        var turn = new TurnRow();
        turn.setId(UUID.randomUUID());
        turn.setConversationId(conversation);
        turn.setTurnSeq(expected + 1);
        turn.setRequestId(request);
        turn.setBindingDigest(binding(question, expected));
        turn.setQuestion(question);
        turn.setAssistantText("");
        turn.setStatus("RUNNING");
        turn.setUsageStatus("NOT_INVOKED");
        turn.setExecutionEpoch(row.getExecutionEpoch());
        turn.setAuthEpoch(authEpoch);
        turn.setTicketHash(RequestSignature.digest(ticket));
        turn.setExecutionTicketDigest(turn.getTicketHash());
        turn.setLeaseUntil(clock.instant().plusSeconds(properties.getLeaseSeconds()));
        turn.setCreatedAt(clock.instant());
        turn.setUpdatedAt(clock.instant());
        ConversationService.checkWrite(mapper.insertTurn(turn));
        row.setLastTurnSeq(turn.getTurnSeq());
        row.setActiveTurnId(turn.getId());
        row.setUpdatedAt(clock.instant());
        ConversationService.checkWrite(mapper.updateConversation(row));
        if (observation != null) observation.begin(user, turn);
        return new BeginResult(conversation, turn.getId(), turn.getTurnSeq(), "RUNNING", false,
                new ExecutionKey(conversation, turn.getId(), user, row.getExecutionEpoch(), authEpoch, ticket));
    }

    private BeginResult replay(TurnRow row, String digest) {
        if (!RequestSignature.constantEquals(row.getBindingDigest(), digest)) throw ConversationService.conflict();
        return new BeginResult(row.getConversationId(), row.getId(), row.getTurnSeq(), row.getStatus(), true, null);
    }

    private void validateQuestion(String question, Long expected) {
        if (question == null || question.isBlank() || ConversationService.length(question) > properties.getMaxQuestionCodepoints()
                || expected == null || expected < 0 || !validUnicode(question)) throw ConversationService.invalid();
    }

    private static String binding(String question, long expected) {
        return RequestSignature.digest(expected + "\\n" + question);
    }

    @Transactional(timeout = 5)
    public void seal(long user, ExecutionKey key, String kind, List<UUID> parents, List<CitationView> citations) {
        sealInternal(user, key, kind, parents, citations, null, false);
    }

    @Transactional(timeout = 5)
    public void sealV2(long user, ExecutionKey key, String kind, List<UUID> parents, List<CitationView> citations,
                       String scopeDigest) {
        sealInternal(user, key, kind, parents, citations, scopeDigest, true);
    }

    private void sealInternal(long user, ExecutionKey key, String kind, List<UUID> parents, List<CitationView> citations,
                              String scopeDigest, boolean versioned) {
        identity.requireEpoch(user, key.authEpoch());
        var handle = identity.require(user);
        if (user != key.ownerUserId() || parents == null || citations == null
                || parents.size() > properties.getHistoryPairs() || citations.size() > properties.getMaxSources())
            throw ConversationService.invalid();
        var conversation = conversations.owned(user, key.conversationId(), true);
        if (!versioned) {
            ConversationService.requireChat(conversation);
        }
        var topic = topicScope(conversation);
        if (versioned) {
            requireDigest(topic, scopeDigest);
        }
        var turn = qualified(conversation, key, true);
        if (!Set.of("MODEL", "NO_RESULTS").contains(kind)) throw ConversationService.invalid();
        String sealDigest;
        try {
            sealDigest = RequestSignature.sha256(json.writeValueAsBytes(Map.of("kind", kind, "parents", parents,
                    "citations", citations)));
        } catch (JsonProcessingException error) {
            throw ConversationService.invalid();
        }
        if (turn.isSourceSealed()) {
            if (!sealDigest.equals(turn.getSealDigest())) throw ConversationService.conflict();
            if (topic != null) {
                requireTopicSources(handle, topic, conversations.declaration(turn));
            }
            if (!conversations.visibleDependencies(handle, List.of(turn)).containsKey(turn.getId()))
                throw ApiException.forbidden("来源声明当前不可使用");
            return;
        }
        if ("NO_RESULTS".equals(kind) && (!parents.isEmpty() || !citations.isEmpty()))
            throw ConversationService.invalid();
        if ("MODEL".equals(kind) && citations.isEmpty()) throw ConversationService.invalid();
        if (new HashSet<>(parents).size() != parents.size()) throw ConversationService.invalid();
        List<TurnRow> parentRows = new ArrayList<>();
        for (UUID parent : parents) {
            var row = mapper.turn(parent);
            if (row == null || row.getConversationId() != key.conversationId() || !"COMPLETED".equals(row.getStatus())
                    || row.getTurnSeq() >= turn.getTurnSeq()) throw ConversationService.conflict();
            parentRows.add(row);
        }
        var inherited = conversations.visibleDependencies(handle, parentRows);
        if (inherited.size() != parentRows.size()) {
            if (topic != null) {
                throw contextChanged();
            }
            throw ApiException.forbidden("历史上下文当前不可使用");
        }
        Set<SourceKey> sources = new HashSet<>();
        inherited.values().forEach(sources::addAll);
        Set<SourceKey> fresh = new HashSet<>();
        for (var citation : citations) {
            if (citation == null || citation.chunkId() <= 0 || citation.title() == null
                    || ConversationService.length(citation.title()) > 2000 || !boundedMetadata(citation))
                throw ConversationService.invalid();
            try {
                fresh.add(new SourceKey(citation.documentId(), citation.versionId()));
            } catch (IllegalArgumentException error) {
                throw ConversationService.invalid();
            }
        }
        if (!documents.visible(handle, fresh).containsAll(fresh)) {
            if (topic != null) {
                throw contextChanged();
            }
            throw ApiException.forbidden("新材料当前不可使用");
        }
        sources.addAll(fresh);
        if (topic != null) {
            requireTopicSources(handle, topic, sources);
            if (citations.stream().map(CitationView::chunkId).distinct().count() != citations.size()
                    || (!citations.isEmpty() && matchingTopicChunks(citations) != citations.size())) {
                throw contextChanged();
            }
        }
        if (sources.size() > properties.getMaxSources()) throw ConversationService.invalid();
        for (var source : sources) {
            var row = new SourceRow();
            row.setTurnId(turn.getId());
            row.setDocumentId(source.documentId());
            row.setVersionId(source.versionId());
            ConversationService.checkWrite(mapper.insertSource(row));
        }
        for (int i = 0; i < citations.size(); i++)
            ConversationService.checkWrite(mapper.insertCitation(citation(turn.getId(), i, citations.get(i))));
        turn.setAnswerKind(kind);
        turn.setSourceSealed(true);
        turn.setExpectedSourceCount(sources.size());
        turn.setSourceDigest(SourceDeclaration.digest(sources));
        turn.setSealDigest(sealDigest);
        save(turn);
    }

    private boolean boundedMetadata(CitationView view) {
        for (String value : new String[]{view.headingPath(), view.structureType(), view.sourceLocator()}) {
            if (value != null && (ConversationService.length(value) > 2000 || !validUnicode(value))) return false;
        }
        return validUnicode(view.title());
    }

    private CitationRow citation(UUID turn, int ordinal, CitationView v) {
        var r = new CitationRow();
        r.setTurnId(turn);
        r.setOrdinal(ordinal);
        r.setDocumentId(v.documentId());
        r.setVersionId(v.versionId());
        r.setChunkId(v.chunkId());
        r.setTitle(v.title());
        r.setVersionNo(v.versionNo());
        r.setPageNo(v.pageNo());
        r.setHeadingPath(v.headingPath());
        r.setStructureType(v.structureType());
        r.setSourceLocator(v.sourceLocator());
        r.setSourceLineStart(v.sourceLineStart());
        r.setSourceLineEnd(v.sourceLineEnd());
        r.setSourceCharStart(v.sourceCharStart());
        r.setSourceCharEnd(v.sourceCharEnd());
        r.setContextTruncated(v.contextTruncated());
        return r;
    }

    @Transactional(timeout = 5)
    public long append(ExecutionKey key, long sequence, String text) {
        identity.requireEpoch(key.ownerUserId(), key.authEpoch());
        var conversation = conversations.owned(key.ownerUserId(), key.conversationId(), true);
        var turn = qualified(conversation, key, true);
        if (!turn.isSourceSealed() || sequence < 1 || text == null || text.isEmpty()
                || ConversationService.length(text) > properties.getBatchCodepoints() || !validUnicode(text))
            throw ConversationService.invalid();
        String digest = RequestSignature.digest(text);
        var old = mapper.batch(turn.getId(), sequence);
        if (old != null) {
            if (!digest.equals(old.getDigest())) throw ConversationService.conflict();
            return turn.getLastBatchSeq();
        }
        if (sequence != turn.getLastBatchSeq() + 1) throw ConversationService.conflict();
        int size = ConversationService.length(text);
        if ((long) turn.getSavedCodepoints() + size > properties.getMaxAnswerCodepoints())
            throw ConversationService.invalid();
        String updated = (turn.getAssistantText() == null ? "" : turn.getAssistantText()) + text;
        if ("NO_RESULTS".equals(turn.getAnswerKind()) && !ConversationService.NO_RESULTS.startsWith(updated))
            throw ConversationService.invalid();
        var batch = new BatchRow();
        batch.setTurnId(turn.getId());
        batch.setBatchSeq(sequence);
        batch.setDigest(digest);
        batch.setCodepoints(size);
        ConversationService.checkWrite(mapper.insertBatch(batch));
        turn.setAssistantText(updated);
        turn.setLastBatchSeq(sequence);
        turn.setSavedCodepoints(turn.getSavedCodepoints() + size);
        save(turn);
        return sequence;
    }

    @Transactional(timeout = 5)
    public void renew(ExecutionKey key) {
        identity.requireEpoch(key.ownerUserId(), key.authEpoch());
        var conversation = conversations.owned(key.ownerUserId(), key.conversationId(), true);
        var turn = qualified(conversation, key, true);
        turn.setLeaseUntil(clock.instant().plusSeconds(properties.getLeaseSeconds()));
        save(turn);
    }

    @Transactional(timeout = 5)
    public void reserve(ExecutionKey key, long department, UUID lease, UUID event, long reserved) {
        identity.requireEpoch(key.ownerUserId(), key.authEpoch());
        var conversation = conversations.owned(key.ownerUserId(), key.conversationId(), true);
        var turn = qualified(conversation, key, true);
        if (department <= 0 || lease == null || event == null || reserved != properties.getReservationTokens())
            throw ConversationService.invalid();
        var old = mapper.settlement(turn.getId());
        if (old != null) {
            if (old.getDepartmentId() != department || !old.getLeaseId().equals(lease) || !old.getEventId().equals(event)
                    || old.getReservedTokens() != reserved) throw ConversationService.conflict();
            return;
        }
        var settlement = new SettlementRow();
        settlement.setTurnId(turn.getId());
        settlement.setUserId(key.ownerUserId());
        settlement.setDepartmentId(department);
        settlement.setLeaseId(lease);
        settlement.setEventId(event);
        settlement.setReservedTokens(reserved);
        settlement.setUsageStatus("NOT_INVOKED");
        settlement.setState("RESERVED");
        settlement.setCreatedAt(clock.instant());
        ConversationService.checkWrite(mapper.insertSettlement(settlement));
        if (observation != null) observation.reserved(settlement);
    }

    @Transactional(timeout = 5)
    public void dispatch(ExecutionKey key) {
        identity.requireEpoch(key.ownerUserId(), key.authEpoch());
        var conversation = conversations.owned(key.ownerUserId(), key.conversationId(), true);
        var turn = qualified(conversation, key, true);
        if (!turn.isSourceSealed() || !"MODEL".equals(turn.getAnswerKind()) || mapper.settlement(turn.getId()) == null)
            throw ConversationService.conflict();
        var topic = topicScope(conversation);
        if (topic != null) {
            requireTopicSources(identity.require(key.ownerUserId()), topic, conversations.declaration(turn));
        }
        turn.setModelDispatchIntent(true);
        turn.setUsageStatus("UNKNOWN");
        turn.setPromptTokens(null);
        turn.setCompletionTokens(null);
        save(turn);
        if (observation != null) observation.dispatched(turn);
    }

    @Transactional(timeout = 5)
    public SettlementRow finish(ExecutionKey key, String status, long lastBatch, boolean finalUsage, Long prompt,
                                Long completion) {
        return finish(key, status, lastBatch, finalUsage, prompt, completion, null);
    }

    @Transactional(timeout = 5)
    public SettlementRow finish(ExecutionKey key, String status, long lastBatch, boolean finalUsage, Long prompt,
                                Long completion, String cancellationReason) {
        if (!Set.of("COMPLETED", "FAILED", "CANCELLED").contains(status)
                || (cancellationReason != null && !("ACCOUNT_REVOKED".equals(cancellationReason) && "CANCELLED".equals(status)))) {
            throw ConversationService.invalid();
        }
        if ("COMPLETED".equals(status)) {
            identity.requireEpoch(key.ownerUserId(), key.authEpoch());
        }
        var conversation = conversations.owned(key.ownerUserId(), key.conversationId(), true);
        var turn = qualified(conversation, key, false);
        boolean revoked = "ACCOUNT_REVOKED".equals(cancellationReason);
        if (!"RUNNING".equals(turn.getStatus())) {
            if (!turn.getStatus().equals(status) || !Objects.equals(turn.getCancellationReason(), cancellationReason)) {
                throw ConversationService.conflict();
            }
            var old = mapper.settlement(turn.getId());
            if (old != null) {
                var usage = UsageSettlement.calculate(turn.isModelDispatchIntent(), finalUsage, prompt, completion,
                        old.getReservedTokens());
                if (!intent(old, status, usage).equals(old.getIntentDigest())) throw ConversationService.conflict();
            }
            if ((!revoked && lastBatch != turn.getLastBatchSeq()) || (revoked && (lastBatch < 0 || lastBatch > turn.getLastBatchSeq()))) {
                throw ConversationService.conflict();
            }
            return old;
        }
        if ("COMPLETED".equals(status)) {
            qualified(conversation, key, true);
        } else if (!turn.getId().equals(conversation.getActiveTurnId())) {
            throw ConversationService.conflict();
        }
        // 撤销时响应可能未知；只保留服务端已确认的前缀，不能借收尾追加新批次。
        if ((!revoked && lastBatch != turn.getLastBatchSeq()) || (revoked && (lastBatch < 0 || lastBatch > turn.getLastBatchSeq()))
                || ("COMPLETED".equals(status) && (!turn.isSourceSealed()
                || ("NO_RESULTS".equals(turn.getAnswerKind()) && !ConversationService.NO_RESULTS.equals(turn.getAssistantText())))))
            throw ConversationService.conflict();
        turn.setCancellationReason(cancellationReason);
        return close(conversation, turn, status, finalUsage, prompt, completion);
    }

    private SettlementRow close(ConversationRow conversation, TurnRow turn, String status, boolean finalUsage,
                                Long prompt, Long completion) {
        return close(conversation, turn, status, finalUsage, prompt, completion, true);
    }

    private SettlementRow close(ConversationRow conversation, TurnRow turn, String status, boolean finalUsage,
                                Long prompt, Long completion, boolean observe) {
        var settlement = mapper.settlement(turn.getId());
        var usage = UsageSettlement.calculate(turn.isModelDispatchIntent(), finalUsage, prompt, completion,
                settlement == null ? properties.getReservationTokens() : settlement.getReservedTokens());
        if (turn.isModelDispatchIntent() && settlement == null) throw ApiException.unavailable("轮次账本不完整");
        turn.setStatus(status);
        turn.setTicketHash(null);
        turn.setLeaseUntil(null);
        turn.setFinishedAt(clock.instant());
        turn.setUsageStatus(usage.status());
        turn.setPromptTokens(usage.promptTokens());
        turn.setCompletionTokens(usage.completionTokens());
        save(turn);
        if (settlement != null) {
            settlement.setUsageStatus(usage.status());
            settlement.setPromptTokens(usage.promptTokens());
            settlement.setCompletionTokens(usage.completionTokens());
            settlement.setChargedTokens(usage.chargedTokens());
            settlement.setGenerationStatus(status);
            settlement.setFinalizedAt(clock.instant().truncatedTo(ChronoUnit.MICROS));
            settlement.setIntentDigest(intent(settlement, status, usage));
            settlement.setState("PENDING");
            settlement.setNextAttemptAt(clock.instant());
            ConversationService.checkWrite(mapper.updateSettlement(settlement));
        }
        conversation.setActiveTurnId(null);
        conversation.setUpdatedAt(clock.instant());
        ConversationService.checkWrite(mapper.updateConversation(conversation));
        if (observe && observation != null) observation.finished(turn, settlement);
        return settlement;
    }

    private String intent(SettlementRow row, String status, UsageSettlement.Value usage) {
        return UsageSettlement.digest(row.getTurnId().toString(), row.getFinalizedAt().toString(),
                row.getLeaseId().toString(), row.getEventId().toString(), row.getUserId(),
                row.getDepartmentId(), row.getReservedTokens(), status, usage);
    }

    @Transactional
    public void recover(long id) {
        var conversation = mapper.lock(id);
        if (conversation == null || conversation.getDeletedAt() != null || conversation.getActiveTurnId() == null)
            return;
        var turn = mapper.lockTurn(conversation.getActiveTurnId());
        if (turn != null && "RUNNING".equals(turn.getStatus()) && !turn.getLeaseUntil().isAfter(clock.instant())) {
            boolean revoked = identity.revoked(conversation.getOwnerUserId(), turn.getAuthEpoch());
            turn.setCancellationReason(revoked ? "ACCOUNT_REVOKED" : null);
            close(conversation, turn, revoked ? "CANCELLED" : "INTERRUPTED", false, null, null);
        }
    }

    @Transactional
    public void delete(long user, long id) {
        identity.require(user);
        var conversation = mapper.lock(id);
        if (conversation == null || conversation.getOwnerUserId() != user) throw ConversationService.missing();
        if (conversation.getDeletedAt() != null) return;
        TurnRow closedTurn = null;
        if (conversation.getActiveTurnId() != null) {
            var turn = mapper.lockTurn(conversation.getActiveTurnId());
            if (turn == null || !"RUNNING".equals(turn.getStatus())) throw ConversationService.conflict();
            close(conversation, turn, "CANCELLED", false, null, null, false);
            closedTurn = turn;
        }
        mapper.clearCitations(id);
        mapper.clearSources(id);
        mapper.scrubTurns(id);
        conversation.setTitle(null);
        conversation.setDeletedAt(clock.instant());
        conversation.setUpdatedAt(clock.instant());
        conversation.setActiveTurnId(null);
        conversation.setExecutionEpoch(Math.addExact(conversation.getExecutionEpoch(), 1));
        ConversationService.checkWrite(mapper.updateConversation(conversation));
        if (conversation.getKind() == ConversationKind.TOPIC) {
            if (topics == null) {
                throw new TopicFailure(TopicError.TOPIC_UNAVAILABLE);
            }
            topics.delete(id);
        }
        if (closedTurn != null && observation != null) observation.finished(closedTurn, mapper.settlement(closedTurn.getId()));
    }

    private TurnRow qualified(ConversationRow conversation, ExecutionKey key, boolean running) {
        if (key.ticket() == null || key.ticket().length() > 64 || key.turnId() == null)
            throw ConversationService.conflict();
        var turn = mapper.lockTurn(key.turnId());
        if (turn == null || turn.getConversationId() != conversation.getId() || key.authEpoch() < 1
                || !Objects.equals(turn.getAuthEpoch(), key.authEpoch())
                || key.executionEpoch() != conversation.getExecutionEpoch() || turn.getExecutionEpoch() != key.executionEpoch()
                || !RequestSignature.constantEquals(turn.getExecutionTicketDigest(),
                RequestSignature.digest(key.ticket())))
            throw ConversationService.conflict();
        if (running && (!"RUNNING".equals(turn.getStatus()) || !turn.getId().equals(conversation.getActiveTurnId())
                || turn.getLeaseUntil() == null || !turn.getLeaseUntil().isAfter(clock.instant())
                || !RequestSignature.constantEquals(turn.getTicketHash(), RequestSignature.digest(key.ticket()))))
            throw ConversationService.conflict();
        return turn;
    }

    @Transactional
    public boolean ackSettlement(UUID turn, String digest) {
        var row = mapper.settlement(turn);
        if (row == null || !RequestSignature.constantEquals(row.getIntentDigest(), digest))
            throw ConversationService.conflict();
        if ("SETTLED".equals(row.getState())) return true;
        if (!"PENDING".equals(row.getState())) return false;
        boolean accepted = mapper.ackSettlement(turn, digest, clock.instant()) == 1;
        if (accepted && observation != null) {
            row.setState("SETTLED"); row.setSettledAt(clock.instant()); observation.settled(row);
        }
        return accepted;
    }

    private void save(TurnRow turn) {
        turn.setUpdatedAt(clock.instant());
        ConversationService.checkWrite(mapper.updateTurn(turn));
    }

    @Transactional(timeout = 5)
    public TopicProtocol.Prepared prepareV2(long user, ExecutionKey key) {
        identity.requireEpoch(user, key.authEpoch());
        var handle = identity.require(user);
        if (user != key.ownerUserId()) {
            throw ConversationService.missing();
        }
        var conversation = conversations.owned(user, key.conversationId(), true);
        var current = qualified(conversation, key, true);
        var topic = topicScope(conversation);
        var rows = mapper.history(conversation.getId(), properties.getHistoryPairs()).stream()
                .filter(row -> row.getConversationId() == conversation.getId() && "COMPLETED".equals(row.getStatus())
                        && row.getTurnSeq() < current.getTurnSeq()
                        && row.getQuestion() != null && row.getAssistantText() != null).toList();
        var dependencies = conversations.visibleDependencies(handle, rows);
        if (topic != null) {
            var union = new HashSet<SourceKey>();
            dependencies.values().forEach(union::addAll);
            var eligible = topicAccess.eligible(handle, topic, union);
            dependencies.entrySet().removeIf(entry -> !eligible.containsAll(entry.getValue()));
        }
        var history = rows.stream().filter(row -> dependencies.containsKey(row.getId()))
                .map(row -> new TopicProtocol.History(row.getId(), row.getTurnSeq(), row.getQuestion(), row.getAssistantText(),
                        dependencies.get(row.getId()).stream().sorted().toList())).toList();
        return new TopicProtocol.Prepared(TopicProtocol.VERSION, conversation.getKind(), conversation.getId(), key.turnId(),
                topic == null ? null : topic.digest(), history);
    }

    @Transactional(timeout = 5)
    public TopicRetrievalQuery topicQuery(long user, ExecutionKey key, String digest, List<UUID> historyIds,
                                         int candidates, int topK) {
        if (historyIds == null || historyIds.size() > 2 || new HashSet<>(historyIds).size() != historyIds.size()) {
            throw ConversationService.invalid();
        }
        var prepared = prepareV2(user, key);
        if (prepared.kind() != ConversationKind.TOPIC || !RequestSignature.constantEquals(prepared.scopeDigest(), digest)) {
            throw contextChanged();
        }
        var selected = prepared.history().stream().filter(history -> historyIds.contains(history.id()))
                .sorted(Comparator.comparingLong(TopicProtocol.History::turnSeq)).toList();
        if (selected.size() != historyIds.size() || !selected.stream().map(TopicProtocol.History::id).toList().equals(historyIds)) {
            throw contextChanged();
        }
        var texts = new ArrayList<String>();
        selected.forEach(history -> texts.add(history.question()));
        var current = mapper.turn(key.turnId());
        if (current == null || current.getQuestion() == null) {
            throw contextChanged();
        }
        texts.add(current.getQuestion());
        var topic = topicScope(conversations.owned(user, key.conversationId(), false));
        requireDigest(topic, digest);
        return new TopicRetrievalQuery(key.conversationId(), key.turnId(), String.join("\n", texts), candidates, topK,
                TopicSearchScope.from(topic));
    }

    private TopicProtocol.State protocolState(ConversationRow row, BeginResult result) {
        var topic = topicScope(row);
        TopicProtocol.Turn turn = null;
        if (result != null) {
            var key = result.execution();
            turn = new TopicProtocol.Turn(result.turnId(), result.turnSeq(), result.status(), result.replayed(), key == null
                    ? null : new TopicProtocol.Execution(key.conversationId(), key.turnId(), key.ownerUserId(), key.executionEpoch(),
                    key.authEpoch(), key.ticket()));
        }
        return new TopicProtocol.State(TopicProtocol.VERSION, row.getKind(), row.getId(), topic == null ? null : topic.digest(), turn);
    }

    private TopicScope topicScope(ConversationRow row) {
        if (row.getKind() == ConversationKind.CHAT) {
            return null;
        }
        if (row.getKind() != ConversationKind.TOPIC || topicScopes == null || topicAccess == null || topicResources == null) {
            throw new TopicFailure(TopicError.TOPIC_UNAVAILABLE);
        }
        return topicScopes.load(row);
    }

    private void requireDigest(TopicScope scope, String digest) {
        if (scope == null ? digest != null : !RequestSignature.constantEquals(scope.digest(), digest)) {
            throw contextChanged();
        }
    }

    private void requireTopicSources(PermissionService.PrincipalHandle handle, TopicScope topic, Set<SourceKey> sources) {
        if (sources == null || !topicAccess.eligible(handle, topic, sources).containsAll(sources)) {
            throw contextChanged();
        }
    }

    private int matchingTopicChunks(List<CitationView> citations) {
        try {
            return topicResources.matchingChunks(citations);
        } catch (DataAccessException failure) {
            throw new TopicFailure(TopicError.TOPIC_UNAVAILABLE);
        }
    }

    private TopicFailure contextChanged() {
        return new TopicFailure(TopicError.TOPIC_CONTEXT_CHANGED);
    }

    public static boolean validUnicode(String text) {
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c == 0) return false;
            if (Character.isHighSurrogate(c)) {
                if (++i >= text.length() || !Character.isLowSurrogate(text.charAt(i))) return false;
            } else if (Character.isLowSurrogate(c)) return false;
        }
        return true;
    }
}

