package com.zhishiku.kb.app.knowledgegap.service;

import com.zhishiku.kb.app.auth.service.AuditScope;
import com.zhishiku.kb.app.auth.service.IdentityAuditService;
import com.zhishiku.kb.app.knowledgegap.mapper.KnowledgeGapTopicMapper;
import com.zhishiku.kb.app.knowledgegap.model.KnowledgeGapTopicInputs;
import com.zhishiku.kb.app.knowledgegap.model.KnowledgeGapTopicRows;
import com.zhishiku.kb.common.api.ApiException;
import com.zhishiku.kb.app.query.QueryException;
import org.junit.jupiter.api.Test;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.annotation.AnnotationTransactionAttributeSource;
import org.springframework.transaction.interceptor.TransactionInterceptor;
import org.springframework.transaction.support.SimpleTransactionStatus;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class KnowledgeGapTopicCatalogServiceTest {
    private static final long ACTOR = 41L;

    @Test
    void createNormalizesNfcAndMatchingReplayKeepsStableIdWithoutAnotherAudit() {
        var access = mock(KnowledgeGapTopicAccess.class);
        var mapper = new MemoryMapper();
        var audit = mock(IdentityAuditService.class);
        when(access.requireManage()).thenReturn(ACTOR);
        var service = new KnowledgeGapTopicCatalogService(access, mapper, audit);

        var first = service.create(new KnowledgeGapTopicInputs.Create("  e\u0301  "), "create-one");
        var replay = service.create(new KnowledgeGapTopicInputs.Create("é"), "create-one");

        assertThat(first.topicId()).isEqualTo(1L);
        assertThat(first.resultVersion()).isZero();
        assertThat(first.replayed()).isFalse();
        assertThat(replay).isEqualTo(new com.zhishiku.kb.app.knowledgegap.model.KnowledgeGapTopicViews.Receipt(1L, 0L, true));
        assertThat(mapper.topics).hasSize(1);
        assertThat(mapper.topics.get(1L).name()).isEqualTo("é");
        assertThat(mapper.catalogRevision).isEqualTo(1);
        assertThatThrownBy(() -> service.create(new KnowledgeGapTopicInputs.Create("é"), "duplicate-normalized"))
                .isInstanceOf(ApiException.class).hasFieldOrPropertyWithValue("httpStatus", 409);
        verify(audit).appendSuccess(eq(AuditScope.KNOWLEDGE_GAP_TOPIC_CREATE), eq("create-one"), eq(ACTOR), eq(1L),
                eq("create"), eq("{}"), contains("\"nameChanged\":true"));
        verify(audit, never()).appendSuccess(eq(AuditScope.KNOWLEDGE_GAP_TOPIC_CREATE), eq("create-one"),
                eq(ACTOR), eq(1L), eq("create"), eq("{}"), contains("é"));
    }

    @Test
    void disabledNamesRemainReservedAndRenameRetainsStableIdentityAndExpectedVersion() {
        var serviceFixture = fixture();
        var created = serviceFixture.service().create(new KnowledgeGapTopicInputs.Create("主题甲"), "create-a");
        var other = serviceFixture.service().create(new KnowledgeGapTopicInputs.Create("主题乙"), "create-b");

        var disabled = serviceFixture.service().setEnabled(other.topicId(), new KnowledgeGapTopicInputs.Enabled(false, 0), "disable-b");
        var renamed = serviceFixture.service().rename(created.topicId(), new KnowledgeGapTopicInputs.Rename("主题丙", 0), "rename-a");

        assertThat(disabled.resultVersion()).isEqualTo(1);
        assertThat(renamed.topicId()).isEqualTo(created.topicId());
        assertThat(renamed.resultVersion()).isEqualTo(1);
        assertThat(serviceFixture.mapper().topics.get(other.topicId())).matches(topic -> !topic.enabled());
        assertThat(serviceFixture.mapper().topics.get(created.topicId())).matches(topic -> topic.name().equals("主题丙"));

        assertThatThrownBy(() -> serviceFixture.service().create(new KnowledgeGapTopicInputs.Create("主题乙"), "create-c"))
                .isInstanceOf(ApiException.class).hasFieldOrPropertyWithValue("httpStatus", 409);
        assertThatThrownBy(() -> serviceFixture.service().rename(created.topicId(),
                new KnowledgeGapTopicInputs.Rename("主题丁", 0), "stale-rename"))
                .isInstanceOf(ApiException.class).hasFieldOrPropertyWithValue("httpStatus", 409);
        assertThatThrownBy(() -> serviceFixture.service().rename(created.topicId(),
                new KnowledgeGapTopicInputs.Rename("主题乙", 1), "conflicting-rename"))
                .isInstanceOf(ApiException.class).hasFieldOrPropertyWithValue("httpStatus", 409);
    }

    @Test
    void enableDisableAndMatchingRenameReplayDoNotDeleteTopicOrRepeatAudit() {
        var serviceFixture = fixture();
        var created = serviceFixture.service().create(new KnowledgeGapTopicInputs.Create("保留主题"), "create");
        var renamed = serviceFixture.service().rename(created.topicId(), new KnowledgeGapTopicInputs.Rename("新名称", 0), "rename");

        var disabled = serviceFixture.service().setEnabled(created.topicId(), new KnowledgeGapTopicInputs.Enabled(false, 1), "disable");
        var reenabled = serviceFixture.service().setEnabled(created.topicId(), new KnowledgeGapTopicInputs.Enabled(true, 2), "enable");
        var replay = serviceFixture.service().rename(created.topicId(),
                new KnowledgeGapTopicInputs.Rename("新名称", 0), "rename");

        assertThat(disabled.resultVersion()).isEqualTo(2);
        assertThat(reenabled.resultVersion()).isEqualTo(3);
        assertThat(replay.topicId()).isEqualTo(created.topicId());
        assertThat(replay.resultVersion()).isEqualTo(1);
        assertThat(replay.replayed()).isTrue();
        assertThat(serviceFixture.mapper().topics).hasSize(1);
        assertThat(serviceFixture.mapper().topics.get(created.topicId()).enabled()).isTrue();
        assertThat(serviceFixture.mapper().catalogRevision).isEqualTo(4);
        verify(serviceFixture.audit()).appendSuccess(eq(AuditScope.KNOWLEDGE_GAP_TOPIC_UPDATE), eq("rename"), eq(ACTOR),
                eq(created.topicId()), eq("rename"), contains("\"version\":0"), contains("\"nameChanged\":true"));
    }

    @Test
    void aDifferentPayloadOrActorCannotReuseAnExistingRequestId() {
        var access = mock(KnowledgeGapTopicAccess.class);
        var mapper = new MemoryMapper();
        var audit = mock(IdentityAuditService.class);
        when(access.requireManage()).thenReturn(ACTOR);
        var service = new KnowledgeGapTopicCatalogService(access, mapper, audit);
        service.create(new KnowledgeGapTopicInputs.Create("名称一"), "shared-request");

        assertThatThrownBy(() -> service.create(new KnowledgeGapTopicInputs.Create("名称二"), "shared-request"))
                .isInstanceOf(ApiException.class).hasFieldOrPropertyWithValue("httpStatus", 409);
        assertThat(mapper.topics).hasSize(1);
        verify(audit).appendSuccess(eq(AuditScope.KNOWLEDGE_GAP_TOPIC_CREATE), eq("shared-request"), eq(ACTOR),
                eq(1L), eq("create"), eq("{}"), contains("\"nameChanged\":true"));
    }

    @Test
    void missingIndependentPermissionStopsBeforeAnyDirectoryOrAuditAccess() {
        var access = mock(KnowledgeGapTopicAccess.class);
        var mapper = mock(KnowledgeGapTopicMapper.class);
        var audit = mock(IdentityAuditService.class);
        when(access.requireManage()).thenThrow(QueryException.forbidden());
        var service = new KnowledgeGapTopicCatalogService(access, mapper, audit);

        assertThatThrownBy(() -> service.create(new KnowledgeGapTopicInputs.Create("不应创建"), "request"))
                .isInstanceOf(QueryException.class).hasFieldOrPropertyWithValue("status", 403);
        verifyNoInteractions(mapper, audit);
    }

    @Test
    void topicWriteAndAuditShareTheSameRollbackBoundaryWithoutDatabase() {
        var access = mock(KnowledgeGapTopicAccess.class);
        var mapper = new MemoryMapper();
        var audit = mock(IdentityAuditService.class);
        when(access.requireManage()).thenReturn(ACTOR);
        doThrow(new IllegalStateException("audit unavailable")).when(audit).appendSuccess(any(AuditScope.class),
                anyString(), eq(ACTOR), anyLong(), anyString(), anyString(), anyString());
        var target = new KnowledgeGapTopicCatalogService(access, mapper, audit);

        var transactionManager = mock(PlatformTransactionManager.class);
        var snapshot = new AtomicReference<MemoryState>();
        when(transactionManager.getTransaction(any(TransactionDefinition.class))).thenAnswer(invocation -> {
            snapshot.set(mapper.snapshot());
            return new SimpleTransactionStatus();
        });
        doAnswer(invocation -> {
            mapper.restore(snapshot.get());
            return null;
        }).when(transactionManager).rollback(any(TransactionStatus.class));
        var proxy = new ProxyFactory(target);
        proxy.addAdvice(new TransactionInterceptor(transactionManager, new AnnotationTransactionAttributeSource()));
        var transactional = (KnowledgeGapTopicCatalogService) proxy.getProxy();

        assertThatThrownBy(() -> transactional.create(new KnowledgeGapTopicInputs.Create("事务主题"), "request"))
                .isInstanceOf(ApiException.class).hasFieldOrPropertyWithValue("httpStatus", 503);
        assertThat(mapper.topics).isEmpty();
        assertThat(mapper.commands).isEmpty();
        assertThat(mapper.catalogRevision).isZero();
    }

    private static Fixture fixture() {
        var access = mock(KnowledgeGapTopicAccess.class);
        var mapper = new MemoryMapper();
        var audit = mock(IdentityAuditService.class);
        when(access.requireManage()).thenReturn(ACTOR);
        return new Fixture(new KnowledgeGapTopicCatalogService(access, mapper, audit), mapper, audit);
    }

    private record Fixture(
            KnowledgeGapTopicCatalogService service,
            MemoryMapper mapper,
            IdentityAuditService audit
    ) {
    }

    private static final class MemoryMapper implements KnowledgeGapTopicMapper {
        private final Map<Long, KnowledgeGapTopicRows.Topic> topics = new HashMap<>();
        private final Map<String, KnowledgeGapTopicRows.Command> commands = new HashMap<>();
        private final Map<Long, KnowledgeGapTopicRows.Assignment> assignments = new HashMap<>();
        private final List<KnowledgeGapTopicRows.History> histories = new ArrayList<>();
        private final Map<String, KnowledgeGapTopicRows.ClassificationCommand> classificationCommands = new HashMap<>();
        private long nextId = 1;
        private long catalogRevision;
        private Instant now = Instant.parse("2026-12-12T00:00:00Z");

        private MemoryState snapshot() {
            return new MemoryState(new HashMap<>(topics), new HashMap<>(commands), new HashMap<>(assignments),
                    new ArrayList<>(histories), new HashMap<>(classificationCommands), nextId, catalogRevision, now);
        }

        private void restore(MemoryState state) {
            topics.clear();
            topics.putAll(state.topics());
            commands.clear();
            commands.putAll(state.commands());
            assignments.clear();
            assignments.putAll(state.assignments());
            histories.clear();
            histories.addAll(state.histories());
            classificationCommands.clear();
            classificationCommands.putAll(state.classificationCommands());
            nextId = state.nextId();
            catalogRevision = state.catalogRevision();
            now = state.now();
        }

        @Override
        public List<KnowledgeGapTopicRows.Topic> list() {
            return topics.values().stream().sorted(Comparator.comparing(KnowledgeGapTopicRows.Topic::name)
                    .thenComparingLong(KnowledgeGapTopicRows.Topic::id)).toList();
        }

        @Override
        public List<KnowledgeGapTopicRows.Topic> enabledTopics() {
            return list().stream().filter(KnowledgeGapTopicRows.Topic::enabled).toList();
        }

        @Override
        public KnowledgeGapTopicRows.Topic find(long topicId) {
            return topics.get(topicId);
        }

        @Override
        public KnowledgeGapTopicRows.Topic lock(long topicId) {
            return topics.get(topicId);
        }

        @Override
        public KnowledgeGapTopicRows.Topic findByName(String name) {
            return topics.values().stream().filter(topic -> topic.name().equals(name)).findFirst().orElse(null);
        }

        @Override
        public int lockCatalog() {
            return 1;
        }

        @Override
        public Long catalogRevision() {
            return catalogRevision;
        }

        @Override
        public int advanceCatalogRevision(long expectedRevision) {
            if (catalogRevision != expectedRevision || catalogRevision == Long.MAX_VALUE) {
                return 0;
            }
            catalogRevision++;
            return 1;
        }

        @Override
        public KnowledgeGapTopicRows.Topic insertTopic(String name, long actorUserId) {
            if (findByName(name) != null) {
                return null;
            }
            Instant created = now;
            var topic = new KnowledgeGapTopicRows.Topic(nextId++, name, true, 0, actorUserId, created, created);
            topics.put(topic.id(), topic);
            now = now.plusSeconds(1);
            return topic;
        }

        @Override
        public KnowledgeGapTopicRows.Topic rename(long topicId, long expectedVersion, String name) {
            var current = topics.get(topicId);
            if (current == null || current.version() != expectedVersion || findByName(name) != null) {
                return null;
            }
            var updated = new KnowledgeGapTopicRows.Topic(topicId, name, current.enabled(), current.version() + 1,
                    current.createdBy(), current.createdAt(), now);
            topics.put(topicId, updated);
            now = now.plusSeconds(1);
            return updated;
        }

        @Override
        public KnowledgeGapTopicRows.Topic setEnabled(long topicId, long expectedVersion, boolean enabled) {
            var current = topics.get(topicId);
            if (current == null || current.version() != expectedVersion) {
                return null;
            }
            var updated = new KnowledgeGapTopicRows.Topic(topicId, current.name(), enabled, current.version() + 1,
                    current.createdBy(), current.createdAt(), now);
            topics.put(topicId, updated);
            now = now.plusSeconds(1);
            return updated;
        }

        @Override
        public KnowledgeGapTopicRows.Command command(String requestId) {
            return commands.get(requestId);
        }

        @Override
        public int insertCommand(KnowledgeGapTopicRows.Command command) {
            return commands.putIfAbsent(command.requestId(), command) == null ? 1 : 0;
        }

        @Override
        public KnowledgeGapTopicRows.Assignment assignment(long gapId) {
            return assignments.get(gapId);
        }

        @Override
        public int lockClassificationRequest(String requestId) {
            return 1;
        }

        @Override
        public KnowledgeGapTopicRows.ClassificationCommand classificationCommand(String requestId) {
            return classificationCommands.get(requestId);
        }

        @Override
        public List<KnowledgeGapTopicRows.History> history(long gapId, Long afterRevision, int limit) {
            return histories.stream().filter(row -> row.gapId() == gapId)
                    .filter(row -> afterRevision == null || row.revision() > afterRevision)
                    .sorted(Comparator.comparingLong(KnowledgeGapTopicRows.History::revision)).limit(limit).toList();
        }

        @Override
        public int insertHistory(KnowledgeGapTopicRows.History history) {
            histories.add(new KnowledgeGapTopicRows.History(history.gapId(), history.revision(), history.fromTopicId(),
                    history.fromTopicName(), history.fromTopicEnabled(), history.toTopicId(), history.toTopicName(),
                    history.toTopicEnabled(), history.actorUserId(), now));
            return 1;
        }

        @Override
        public int insertClassificationCommand(KnowledgeGapTopicRows.ClassificationCommand command) {
            return classificationCommands.putIfAbsent(command.requestId(), command) == null ? 1 : 0;
        }
    }

    private record MemoryState(
            Map<Long, KnowledgeGapTopicRows.Topic> topics,
            Map<String, KnowledgeGapTopicRows.Command> commands,
            Map<Long, KnowledgeGapTopicRows.Assignment> assignments,
            List<KnowledgeGapTopicRows.History> histories,
            Map<String, KnowledgeGapTopicRows.ClassificationCommand> classificationCommands,
            long nextId,
            long catalogRevision,
            Instant now
    ) {
    }
}
