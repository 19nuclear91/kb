package com.zhishiku.kb.app.service.impl.topic;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.zhishiku.kb.app.auth.service.ConversationIdentityGate;
import com.zhishiku.kb.app.auth.service.PermissionService;
import com.zhishiku.kb.app.conversation.mapper.ConversationMapper;
import com.zhishiku.kb.app.conversation.model.ConversationRow;
import com.zhishiku.kb.app.conversation.service.ConversationProperties;
import com.zhishiku.kb.app.domain.topic.TopicMemberRow;
import com.zhishiku.kb.app.domain.topic.TopicRow;
import com.zhishiku.kb.app.mapper.topic.TopicMapper;
import com.zhishiku.kb.app.mapper.topic.TopicResourceMapper;
import com.zhishiku.kb.app.search.config.SearchExecutionProperties;
import com.zhishiku.kb.app.search.config.SearchLimitsProperties;
import com.zhishiku.kb.app.search.execution.SearchAdmission;
import com.zhishiku.kb.app.search.execution.SearchExecutor;
import com.zhishiku.kb.app.search.execution.SearchResponseEncoder;
import com.zhishiku.kb.app.search.execution.SearchTransaction;
import com.zhishiku.kb.app.service.topic.TopicAccessService;
import com.zhishiku.kb.app.service.topic.TopicScopeService;
import com.zhishiku.kb.app.service.topic.TopicWorkspaceService;
import com.zhishiku.kb.common.security.PermissionScope;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.AnnotationTransactionAttributeSource;
import org.springframework.transaction.interceptor.TransactionInterceptor;
import org.springframework.transaction.support.AbstractPlatformTransactionManager;
import org.springframework.transaction.support.DefaultTransactionStatus;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** 注解事务代理与内存快照仓储；不模拟PostgreSQL隔离或证明真实锁行为。 */
final class TopicWorkspaceFixture implements AutoCloseable {
    final ConversationMapper conversations = mock(ConversationMapper.class);
    final TopicMapper topics = mock(TopicMapper.class);
    final TopicResourceMapper resources = mock(TopicResourceMapper.class);
    final ConversationIdentityGate identity = mock(ConversationIdentityGate.class);
    final PermissionService permissions = mock(PermissionService.class);
    final PermissionService.PrincipalHandle handle = mock(PermissionService.PrincipalHandle.class);
    final TopicAccessService access = mock(TopicAccessService.class);
    final TopicScopeService scopes = mock(TopicScopeService.class);
    final ConversationProperties properties = new ConversationProperties();
    final SearchTransaction queryTransaction = mock(SearchTransaction.class);
    final SearchExecutor executor;
    final Map<String, ConversationRow> rows = new HashMap<>();
    final Map<Long, TopicRow> headers = new HashMap<>();
    final List<TopicMemberRow> members = new ArrayList<>();
    final Transactions transactions = new Transactions();
    final TopicWorkspaceService service;
    boolean failSecondMember;

    TopicWorkspaceFixture() {
        this(SearchExecutionProperties.defaults());
    }

    TopicWorkspaceFixture(SearchExecutionProperties limits) {
        executor = new SearchExecutor(limits, new SearchAdmission(limits));
        properties.getTopic().setEnabled(true);
        when(identity.require(anyLong())).thenReturn(handle);
        when(permissions.resolve(handle, "view")).thenReturn(PermissionScope.of(7, (short) 2, List.of(99L), List.of("1:7")));
        when(queryTransaction.executeSnapshot(any())).thenAnswer(call -> ((Supplier<?>) call.getArgument(0)).get());
        when(conversations.findCreation(anyLong(), anyString())).thenAnswer(call -> rows.get(call.getArgument(0) + ":" + call.getArgument(1)));
        when(conversations.find(anyLong())).thenAnswer(call -> rows.values().stream()
                .filter(row -> row.getId().equals(call.getArgument(0))).findFirst().orElse(null));
        when(conversations.lock(anyLong())).thenAnswer(call -> conversations.find(call.getArgument(0)));
        when(conversations.updateConversation(any())).thenReturn(1);
        when(topics.delete(anyLong())).thenAnswer(call -> {
            long id = call.getArgument(0);
            assertThat(conversations.find(id).getDeletedAt()).isNotNull();
            headers.remove(id);
            members.removeIf(member -> member.conversationId() == id);
            return 1;
        });
        when(conversations.insertConversation(any())).thenAnswer(call -> {
            assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isTrue();
            ConversationRow row = call.getArgument(0);
            String key = row.getOwnerUserId() + ":" + row.getCreateRequestId();
            if (rows.containsKey(key)) {
                return 0;
            }
            row.setId(100L + rows.size());
            rows.put(key, row);
            return 1;
        });
        when(topics.insert(any())).thenAnswer(call -> {
            assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isTrue();
            TopicRow row = call.getArgument(0);
            headers.put(row.conversationId(), row);
            return 1;
        });
        when(topics.insertMember(any())).thenAnswer(call -> {
            assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isTrue();
            TopicMemberRow row = call.getArgument(0);
            if (failSecondMember && row.ordinal() == 1) {
                return 0;
            }
            members.add(row);
            return 1;
        });
        var target = new DefaultTopicWorkspaceService(conversations, topics, resources, identity, permissions, access,
                scopes, properties, executor, queryTransaction, new SearchResponseEncoder(new ObjectMapper(), SearchLimitsProperties.defaults()));
        service = proxy(target);
    }

    <T> T proxy(T target) {
        var interceptor = new TransactionInterceptor();
        interceptor.setTransactionManager(transactions);
        interceptor.setTransactionAttributeSource(new AnnotationTransactionAttributeSource());
        var factory = new ProxyFactory(target);
        factory.setProxyTargetClass(true);
        factory.addAdvice(interceptor);
        @SuppressWarnings("unchecked")
        T result = (T) factory.getProxy();
        return result;
    }

    @Override
    public void close() {
        executor.close();
    }

    final class Transactions extends AbstractPlatformTransactionManager {
        private final ReentrantLock lock = new ReentrantLock();
        int commits;
        int rollbacks;

        private final class Snapshot {
            Map<String, ConversationRow> rowsBefore;
            Map<Long, TopicRow> headersBefore;
            List<TopicMemberRow> membersBefore;
        }

        @Override
        protected Object doGetTransaction() {
            return new Snapshot();
        }

        @Override
        protected void doBegin(Object transaction, TransactionDefinition definition) {
            lock.lock();
            var snapshot = (Snapshot) transaction;
            snapshot.rowsBefore = new HashMap<>(rows);
            snapshot.headersBefore = new HashMap<>(headers);
            snapshot.membersBefore = new ArrayList<>(members);
            assertThat(definition.getTimeout()).isIn(5, TransactionDefinition.TIMEOUT_DEFAULT);
        }

        @Override
        protected void doCommit(DefaultTransactionStatus status) {
            commits++;
        }

        @Override
        protected void doRollback(DefaultTransactionStatus status) {
            var snapshot = (Snapshot) status.getTransaction();
            rows.clear();
            rows.putAll(snapshot.rowsBefore);
            headers.clear();
            headers.putAll(snapshot.headersBefore);
            members.clear();
            members.addAll(snapshot.membersBefore);
            rollbacks++;
        }

        @Override
        protected void doCleanupAfterCompletion(Object transaction) {
            lock.unlock();
        }
    }
}
