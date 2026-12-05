package com.zhishiku.kb.app.service.impl.topic;

import com.zhishiku.kb.app.auth.service.ConversationIdentityGate;
import com.zhishiku.kb.app.auth.service.PermissionService;
import com.zhishiku.kb.app.conversation.mapper.ConversationMapper;
import com.zhishiku.kb.app.conversation.model.ConversationRow;
import com.zhishiku.kb.app.conversation.service.ConversationProperties;
import com.zhishiku.kb.app.domain.req.topic.TopicRequests;
import com.zhishiku.kb.app.domain.topic.TopicMemberRow;
import com.zhishiku.kb.app.domain.topic.TopicRow;
import com.zhishiku.kb.app.domain.vo.topic.TopicViews;
import com.zhishiku.kb.app.enums.topic.TopicError;
import com.zhishiku.kb.app.mapper.topic.TopicMapper;
import com.zhishiku.kb.app.mapper.topic.TopicResourceMapper;
import com.zhishiku.kb.app.query.QueryCursor;
import com.zhishiku.kb.app.query.QueryParameters;
import com.zhishiku.kb.app.search.execution.SearchBudget;
import com.zhishiku.kb.app.search.execution.SearchExecutor;
import com.zhishiku.kb.app.search.execution.SearchMetrics;
import com.zhishiku.kb.app.search.execution.SearchResponseEncoder;
import com.zhishiku.kb.app.search.execution.SearchTransaction;
import com.zhishiku.kb.app.service.topic.TopicAccessService;
import com.zhishiku.kb.app.service.topic.TopicFailure;
import com.zhishiku.kb.app.service.topic.TopicScopeService;
import com.zhishiku.kb.app.service.topic.TopicWorkspaceService;
import com.zhishiku.kb.common.conversation.RequestSignature;
import com.zhishiku.kb.common.domain.dto.topic.TopicProtocol;
import com.zhishiku.kb.common.enums.topic.ConversationKind;
import com.zhishiku.kb.common.enums.topic.TopicScopeType;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.TransactionException;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.Map;

/** 创建只保存完整原意图；读取不受新创建开关影响。 */
@Service
@RequiredArgsConstructor
@ConditionalOnProperty(prefix = "kb.conversation", name = "enabled", havingValue = "true")
public class DefaultTopicWorkspaceService implements TopicWorkspaceService {
    private final ConversationMapper conversations;
    private final TopicMapper topics;
    private final TopicResourceMapper resources;
    private final ConversationIdentityGate identity;
    private final PermissionService permissions;
    private final TopicAccessService access;
    private final TopicScopeService scopes;
    private final ConversationProperties properties;
    private final SearchExecutor executor;
    private final SearchTransaction transaction;
    private final SearchResponseEncoder encoder;

    @Override
    public TopicViews.Options options(long user) {
        identity.require(user);
        var config = properties.getTopic();
        return new TopicViews.Options(TopicProtocol.VERSION, config.isEnabled(), config.getMaxSpaces(), config.getMaxDocuments());
    }

    @Override
    @Transactional(timeout = 5)
    public TopicViews.Created create(long user, TopicRequests.Create request) {
        var handle = identity.require(user);
        var scope = request.scope();
        String digest = scope.creationDigest(request.title());
        try {
            var existing = conversations.findCreation(user, request.requestId());
            if (existing != null) {
                return replay(existing, digest);
            }
            enabled();
            int limit = scope.type() == TopicScopeType.SPACES ? properties.getTopic().getMaxSpaces()
                    : properties.getTopic().getMaxDocuments();
            if (scope.ids().size() > limit) {
                throw new TopicFailure(TopicError.INVALID_INPUT);
            }
            access.requireSelectable(handle, scope);
            var row = new ConversationRow();
            row.setKind(ConversationKind.TOPIC);
            row.setOwnerUserId(user);
            row.setTitle(request.title());
            row.setCreateRequestId(request.requestId());
            row.setCreationDigest(digest);
            row.setCreatedAt(Instant.now());
            row.setUpdatedAt(row.getCreatedAt());
            int count = conversations.insertConversation(row);
            if (count == 0) {
                return replay(conversations.findCreation(user, request.requestId()), digest);
            }
            write(count);
            if (row.getId() == null || row.getId() <= 0) {
                throw unavailable();
            }
            write(topics.insert(new TopicRow(row.getId(), scope.type(), scope.ids().size(), scope.digest())));
            for (int ordinal = 0; ordinal < scope.ids().size(); ordinal++) {
                write(topics.insertMember(new TopicMemberRow(row.getId(), ordinal, scope.ids().get(ordinal))));
            }
            return new TopicViews.Created(TopicProtocol.VERSION, row.getId().toString(), false);
        } catch (DataAccessException failure) {
            throw unavailable();
        }
    }

    @Override
    @Transactional(readOnly = true, timeout = 5)
    public TopicViews.Scope scope(long user, long conversationId) {
        var handle = identity.require(user);
        try {
            var conversation = conversations.find(conversationId);
            if (conversation == null || conversation.getOwnerUserId() != user || conversation.getDeletedAt() != null
                    || conversation.getKind() != ConversationKind.TOPIC) {
                throw new TopicFailure(TopicError.UNAVAILABLE_TARGET);
            }
            var scope = scopes.load(conversation);
            return new TopicViews.Scope(TopicProtocol.VERSION, Long.toString(conversationId), scope.type(),
                    access.members(handle, scope), Instant.now());
        } catch (DataAccessException failure) {
            throw unavailable();
        }
    }

    @Override
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public TopicViews.Candidates candidates(long user, TopicScopeType type, TopicRequests.Candidates request) {
        String kind = "topic-" + type.name();
        Map<String, Object> filters = Map.of("user", user, "keyword", request.keyword(), "limit", request.limit());
        var cursor = QueryCursor.decode(request.cursor(), kind);
        if (cursor != null) {
            cursor.verify(kind, filters);
        }
        return executor.execute(user, SearchMetrics.Operation.TOPIC_CANDIDATES, execution -> {
            try {
                var permission = executor.required(execution, SearchBudget.Stage.AUTHORIZATION,
                        () -> {
                            var handle = identity.require(user);
                            enabled();
                            return permissions.resolve(handle, PermissionService.PERM_VIEW);
                        });
                var rows = executor.required(execution, SearchBudget.Stage.RETRIEVAL,
                        () -> transaction.executeSnapshot(() -> resources.candidates(type, null,
                                request.keyword().isEmpty() ? null : QueryParameters.like(request.keyword()),
                                cursor == null ? null : cursor.id(), request.limit() + 1, permission.visibleSpaceIdList(),
                                List.of(permission.principalKeys()), permission.clearanceLevel())));
                if (rows == null || rows.size() > request.limit() + 1) {
                    throw unavailable();
                }
                long previous = cursor == null ? 0 : cursor.id();
                for (var row : rows) {
                    if (row == null || row.id() <= previous || row.label() == null
                            || (type == TopicScopeType.DOCUMENTS && row.spaceName() == null)) {
                        throw unavailable();
                    }
                    previous = row.id();
                }
                boolean more = rows.size() > request.limit();
                var page = rows.subList(0, Math.min(rows.size(), request.limit()));
                var result = new TopicViews.Candidates(TopicProtocol.VERSION,
                        page.stream().map(row -> new TopicViews.Candidate(Long.toString(row.id()), row.label(), row.spaceName())).toList(),
                        more, more ? QueryCursor.encode(kind, filters, page.getLast().id()) : null);
                execution.resultCount(page.size());
                executor.required(execution, SearchBudget.Stage.RESPONSE, () -> encoder.encodeValue(result));
                return result;
            } catch (DataAccessException | TransactionException failure) {
                throw unavailable();
            }
        });
    }

    private TopicViews.Created replay(ConversationRow row, String digest) {
        if (row == null) {
            throw unavailable();
        }
        if (row.getDeletedAt() != null) {
            throw new TopicFailure(TopicError.UNAVAILABLE_TARGET);
        }
        if (row.getKind() != ConversationKind.TOPIC || !RequestSignature.constantEquals(row.getCreationDigest(), digest)) {
            throw new TopicFailure(TopicError.CONFLICT);
        }
        return new TopicViews.Created(TopicProtocol.VERSION, row.getId().toString(), true);
    }

    private void enabled() {
        if (!properties.getTopic().isEnabled()) {
            throw unavailable();
        }
    }

    private void write(int count) {
        if (count != 1) {
            throw unavailable();
        }
    }

    private TopicFailure unavailable() {
        return new TopicFailure(TopicError.TOPIC_UNAVAILABLE);
    }
}
