package com.zhishiku.kb.app.knowledgegap.service;

import com.zhishiku.kb.app.auth.service.IdentityQueryService;
import com.zhishiku.kb.app.auth.service.PermissionService;
import com.zhishiku.kb.app.knowledgegap.mapper.KnowledgeGapMapper;
import com.zhishiku.kb.app.knowledgegap.mapper.KnowledgeGapTopicMapper;
import com.zhishiku.kb.app.knowledgegap.model.KnowledgeGapRows;
import com.zhishiku.kb.app.knowledgegap.model.KnowledgeGapTopicInputs;
import com.zhishiku.kb.app.knowledgegap.model.KnowledgeGapTopicRows;
import com.zhishiku.kb.app.knowledgegap.model.KnowledgeGapTopicViews;
import com.zhishiku.kb.app.query.QueryCursor;
import com.zhishiku.kb.app.query.QueryPage;
import com.zhishiku.kb.app.query.QueryParameters;
import com.zhishiku.kb.common.api.ApiException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/** 主主题分类与问题修订、追加历史及命令回执原子提交，完全独立于工作流版本。 */
@Service
public class KnowledgeGapTopicClassificationService {
    private static final String HISTORY_CURSOR = "knowledge-gap-topic-history";

    private final KnowledgeGapAccess access;
    private final KnowledgeGapMapper gaps;
    private final KnowledgeGapTopicMapper topics;
    private final IdentityQueryService identities;

    public KnowledgeGapTopicClassificationService(KnowledgeGapAccess access, KnowledgeGapMapper gaps,
                                                  KnowledgeGapTopicMapper topics, IdentityQueryService identities) {
        this.access = access;
        this.gaps = gaps;
        this.topics = topics;
        this.identities = identities;
    }

    @Transactional(readOnly = true, timeout = 5)
    public List<KnowledgeGapTopicViews.Topic> enabledTopics() {
        return KnowledgeGapFailures.guarded(() -> {
            PermissionService.PrincipalHandle actor = access.current();
            access.requireClassificationEligibility(actor);
            List<KnowledgeGapTopicRows.Topic> rows = topics.enabledTopics();
            if (rows == null) {
                throw KnowledgeGapFailures.unavailable();
            }
            return rows.stream().map(KnowledgeGapTopicClassificationService::catalogView).toList();
        });
    }

    @Transactional(readOnly = true, timeout = 3)
    public void requireClassificationAccess(long gapId) {
        KnowledgeGapFailures.guarded(() -> {
            KnowledgeGapTopicInputs.positiveId(Long.toString(gapId));
            PermissionService.PrincipalHandle actor = access.current();
            KnowledgeGapRows.Gap gap = access.requireVisible(actor, gapId);
            access.requireClassification(actor, gap);
            return null;
        });
    }

    @Transactional(timeout = 5)
    public KnowledgeGapTopicViews.ClassificationReceipt classify(long gapId,
                                                                  KnowledgeGapTopicInputs.Classification input,
                                                                  String rawRequestId) {
        return KnowledgeGapFailures.guarded(() -> {
            KnowledgeGapTopicInputs.positiveId(Long.toString(gapId));
            if (input == null) {
                throw KnowledgeGapTopicInputs.invalid();
            }
            String requestId = KnowledgeGapTopicInputs.requestId(rawRequestId);
            PermissionService.PrincipalHandle initialActor = access.current();
            KnowledgeGapRows.Gap visible = access.requireVisible(initialActor, gapId);
            access.requireClassification(initialActor, visible);

            gaps.configureLockTimeout();
            if (topics.lockClassificationRequest(requestId) != 1) {
                throw KnowledgeGapFailures.unavailable();
            }
            PermissionService.PrincipalHandle actor = access.current();
            if (actor.userId() != initialActor.userId()) {
                throw ApiException.forbidden("知识问题单分类资格已变化");
            }
            KnowledgeGapRows.Gap gap = gaps.lock(gapId, actor.userId());
            if (gap == null || gap.id() != gapId) {
                throw ApiException.notFound("知识问题单不存在或不可访问");
            }
            access.requireClassification(actor, gap);
            KnowledgeGapTopicRows.Assignment assignment = assignment(gapId);

            String digest = digest(actor.userId(), gapId, input.expectedTopicRevision(), input.topicId());
            KnowledgeGapTopicRows.ClassificationCommand previous = topics.classificationCommand(requestId);
            if (previous != null) {
                return replay(previous, actor.userId(), gapId, input.expectedTopicRevision(), digest);
            }
            if (gap.state().terminal()) {
                throw ApiException.conflict("终态知识问题不能修改主题分类");
            }
            if (assignment.topicRevision() != input.expectedTopicRevision()) {
                throw ApiException.conflict("知识问题主题修订已变化，请重新读取");
            }

            KnowledgeGapTopicRows.Topic target = null;
            if (input.topicId() != null) {
                target = topics.lock(input.topicId());
                if (target == null || target.id() != input.topicId() || !target.enabled()) {
                    throw ApiException.conflict("所选主题已不可用，请重新读取主题目录");
                }
                catalogView(target);
            }
            boolean changed = !Objects.equals(assignment.currentTopicId(), input.topicId());
            long resultRevision = changed ? nextRevision(assignment.topicRevision()) : assignment.topicRevision();
            if (changed) {
                int updated = gaps.updateTopicClassification(gapId, assignment.topicRevision(), input.topicId(), resultRevision);
                if (updated != 1) {
                    throw ApiException.conflict("知识问题主题修订已变化，请重新读取");
                }
                var history = new KnowledgeGapTopicRows.History(gapId, resultRevision, assignment.currentTopicId(),
                        assignment.currentTopicName(), assignment.currentTopicEnabled(), input.topicId(),
                        target == null ? null : target.name(), target == null ? null : target.enabled(),
                        actor.userId(), null);
                if (topics.insertHistory(history) != 1) {
                    throw KnowledgeGapFailures.unavailable();
                }
            }
            var receipt = new KnowledgeGapTopicViews.ClassificationReceipt(gapId, input.topicId(), resultRevision,
                    changed, false);
            var command = new KnowledgeGapTopicRows.ClassificationCommand(requestId, actor.userId(), gapId,
                    input.expectedTopicRevision(), digest, input.topicId(), resultRevision, changed);
            if (topics.insertClassificationCommand(command) != 1) {
                throw KnowledgeGapFailures.unavailable();
            }
            return receipt;
        });
    }

    @Transactional(readOnly = true, timeout = 5)
    public KnowledgeGapTopicViews.HistoryPage history(String rawGapId, Map<String, List<String>> rawParameters) {
        return KnowledgeGapFailures.guarded(() -> {
            PermissionService.PrincipalHandle actor = access.current();
            long gapId = QueryParameters.positiveValue(rawGapId);
            access.requireVisible(actor, gapId);
            QueryParameters parameters = new QueryParameters(rawParameters, "limit", "cursor");
            Map<String, Object> filters = QueryParameters.filters("actor", actor.userId(), "gapId", gapId);
            QueryCursor cursor = decodeCursor(parameters, filters);
            Long afterRevision = cursor == null ? null : cursor.id();
            int limit = parameters.limit();

            KnowledgeGapTopicRows.Assignment assignment = assignment(gapId);
            List<KnowledgeGapTopicRows.History> rows = topics.history(gapId, afterRevision, limit + 1);
            validateHistoryRows(rows, gapId, afterRevision, limit);
            QueryPage<KnowledgeGapTopicRows.History> page = QueryPage.slice(rows, limit,
                    row -> QueryCursor.encode(HISTORY_CURSOR, filters, row.revision()));

            Set<Long> actorIds = new LinkedHashSet<>();
            for (KnowledgeGapTopicRows.History row : page.items()) {
                actorIds.add(row.actorUserId());
            }
            Map<Long, String> labels = identities.labels(actorIds);
            if (labels == null || !actorIds.containsAll(labels.keySet())) {
                throw KnowledgeGapFailures.unavailable();
            }
            var items = new ArrayList<KnowledgeGapTopicViews.HistoryItem>();
            for (KnowledgeGapTopicRows.History row : page.items()) {
                items.add(new KnowledgeGapTopicViews.HistoryItem(row.revision(),
                        reference(row.fromTopicId(), row.fromTopicName(), row.fromTopicEnabled()),
                        reference(row.toTopicId(), row.toTopicName(), row.toTopicEnabled()),
                        new KnowledgeGapTopicViews.Actor(row.actorUserId(), labels.get(row.actorUserId())), row.occurredAt()));
            }
            return new KnowledgeGapTopicViews.HistoryPage(
                    reference(assignment.currentTopicId(), assignment.currentTopicName(), assignment.currentTopicEnabled()),
                    assignment.topicRevision(), items, page.hasMore(), page.nextCursor());
        });
    }

    private KnowledgeGapTopicRows.Assignment assignment(long gapId) {
        KnowledgeGapTopicRows.Assignment row = topics.assignment(gapId);
        if (row == null || row.gapId() != gapId || row.topicRevision() < 0) {
            throw KnowledgeGapFailures.unavailable();
        }
        reference(row.currentTopicId(), row.currentTopicName(), row.currentTopicEnabled());
        return row;
    }

    private static void validateHistoryRows(List<KnowledgeGapTopicRows.History> rows, long gapId,
                                            Long afterRevision, int limit) {
        if (rows == null || rows.size() > limit + 1) {
            throw KnowledgeGapFailures.unavailable();
        }
        long previous = afterRevision == null ? 0 : afterRevision;
        for (KnowledgeGapTopicRows.History row : rows) {
            if (row == null || row.gapId() != gapId || row.revision() <= previous || row.actorUserId() <= 0
                    || row.occurredAt() == null || Objects.equals(row.fromTopicId(), row.toTopicId())) {
                throw KnowledgeGapFailures.unavailable();
            }
            reference(row.fromTopicId(), row.fromTopicName(), row.fromTopicEnabled());
            reference(row.toTopicId(), row.toTopicName(), row.toTopicEnabled());
            previous = row.revision();
        }
    }

    private static KnowledgeGapTopicViews.TopicReference reference(Long topicId, String name, Boolean enabled) {
        if (topicId == null) {
            if (name != null || enabled != null) {
                throw KnowledgeGapFailures.unavailable();
            }
            return null;
        }
        if (topicId <= 0 || name == null || enabled == null
                || !canonicalName(name)) {
            throw KnowledgeGapFailures.unavailable();
        }
        return new KnowledgeGapTopicViews.TopicReference(topicId, name, enabled);
    }

    private static KnowledgeGapTopicViews.Topic catalogView(KnowledgeGapTopicRows.Topic topic) {
        if (topic == null || topic.id() <= 0 || topic.version() < 0 || topic.createdBy() <= 0
                || topic.createdAt() == null || topic.updatedAt() == null
                || !canonicalName(topic.name())
                || topic.updatedAt().isBefore(topic.createdAt())) {
            throw KnowledgeGapFailures.unavailable();
        }
        return new KnowledgeGapTopicViews.Topic(topic.id(), topic.name(), topic.enabled(), topic.version(),
                topic.createdAt(), topic.updatedAt());
    }

    private static boolean canonicalName(String value) {
        try {
            return KnowledgeGapTopicInputs.normalizeName(value).equals(value);
        } catch (ApiException invalid) {
            return false;
        }
    }

    private static long nextRevision(long revision) {
        if (revision < 0 || revision == Long.MAX_VALUE) {
            throw ApiException.conflict("知识问题主题修订无法继续递增");
        }
        return revision + 1;
    }

    private static KnowledgeGapTopicViews.ClassificationReceipt replay(
            KnowledgeGapTopicRows.ClassificationCommand previous, long actor, long gapId,
            long expectedTopicRevision, String digest
    ) {
        if (previous.actorUserId() != actor || previous.gapId() != gapId
                || previous.expectedTopicRevision() != expectedTopicRevision
                || !Objects.equals(previous.inputDigest(), digest)) {
            throw ApiException.conflict("请求标识已绑定其他分类命令");
        }
        long expectedResultRevision;
        try {
            expectedResultRevision = Math.addExact(expectedTopicRevision, previous.changed() ? 1 : 0);
        } catch (ArithmeticException corrupted) {
            throw KnowledgeGapFailures.unavailable();
        }
        if (previous.resultTopicRevision() != expectedResultRevision
                || previous.resultTopicId() != null && previous.resultTopicId() <= 0) {
            throw KnowledgeGapFailures.unavailable();
        }
        return new KnowledgeGapTopicViews.ClassificationReceipt(gapId, previous.resultTopicId(),
                previous.resultTopicRevision(), previous.changed(), true);
    }

    private static String digest(long actor, long gapId, long expectedTopicRevision, Long topicId) {
        String value = String.join("\u0000", "KNOWLEDGE_GAP_TOPIC_CLASSIFICATION_V1", Long.toString(actor),
                Long.toString(gapId), Long.toString(expectedTopicRevision), topicId == null ? "" : topicId.toString());
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(hash);
        } catch (NoSuchAlgorithmException unavailable) {
            throw KnowledgeGapFailures.unavailable();
        }
    }

    private static QueryCursor decodeCursor(QueryParameters parameters, Map<String, Object> filters) {
        QueryCursor cursor = QueryCursor.decode(parameters.cursor(), HISTORY_CURSOR);
        if (cursor != null) {
            cursor.verify(HISTORY_CURSOR, filters);
        }
        return cursor;
    }

}
