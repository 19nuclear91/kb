package com.zhishiku.kb.app.search.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.zhishiku.kb.app.auth.service.PermissionService;
import com.zhishiku.kb.app.config.TopicProtocolJson;
import com.zhishiku.kb.app.domain.dto.topic.TopicRetrievalQuery;
import com.zhishiku.kb.app.domain.dto.topic.TopicSearchScope;
import com.zhishiku.kb.app.embedding.service.EmbeddingControlService;
import com.zhishiku.kb.app.search.config.SearchExecutionProperties;
import com.zhishiku.kb.app.search.config.SearchLimitsProperties;
import com.zhishiku.kb.app.search.embedding.EmbeddingInstanceReadiness;
import com.zhishiku.kb.app.search.execution.SearchAdmission;
import com.zhishiku.kb.app.search.execution.SearchExecutor;
import com.zhishiku.kb.app.search.execution.SearchMetrics;
import com.zhishiku.kb.app.search.execution.SearchResponseEncoder;
import com.zhishiku.kb.app.search.execution.SearchStageFailure;
import com.zhishiku.kb.app.search.execution.SearchTransaction;
import com.zhishiku.kb.app.search.mapper.SearchMapper;
import com.zhishiku.kb.app.search.model.ChunkHit;
import com.zhishiku.kb.app.search.model.SearchFailure;
import com.zhishiku.kb.app.search.rerank.RerankClient;
import com.zhishiku.kb.common.domain.dto.topic.TopicProtocol;
import com.zhishiku.kb.common.domain.dto.topic.TopicScope;
import com.zhishiku.kb.common.embedding.EmbeddingClientRegistry;
import com.zhishiku.kb.common.embedding.EmbeddingControl;
import com.zhishiku.kb.common.embedding.PreparedEmbeddingQuery;
import com.zhishiku.kb.common.embedding.ProfileEmbeddingClient;
import com.zhishiku.kb.common.enums.topic.TopicScopeType;
import com.zhishiku.kb.common.security.PermissionScope;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.List;
import java.util.UUID;
import java.util.Optional;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyShort;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class TopicSearchServiceTest {
    @Test
    void embeddingFailureAndProfileSwitchBothRetainTopicScope() {
        var config = SearchExecutionProperties.defaults();
        try (var executor = new SearchExecutor(config, new SearchAdmission(config))) {
            var permissions = mock(PermissionService.class);
            var permission = PermissionScope.of(7, (short) 2, List.of(99L), List.of("1:7"));
            when(permissions.resolve(7, "view")).thenReturn(permission);
            var control = mock(EmbeddingControlService.class);
            var active = new EmbeddingControl("ACTIVE", "p", "fingerprint", null, null, 1, null);
            when(control.current()).thenReturn(active);
            var registry = mock(EmbeddingClientRegistry.class);
            var embedding = mock(ProfileEmbeddingClient.class);
            when(registry.find("p", "fingerprint")).thenReturn(Optional.of(embedding));
            when(embedding.embed(any(), any())).thenThrow(new SearchStageFailure(SearchStageFailure.Reason.UPSTREAM));
            var retrieval = mock(QueryRetrievalService.class);
            var topic = TopicSearchScope.from(new TopicScope(TopicScopeType.DOCUMENTS, List.of(11L, 12L)));
            when(retrieval.retrieveTopic("question", null, permission, 50, topic)).thenReturn(List.of());
            var limits = SearchLimitsProperties.defaults();
            var service = new SearchService(permissions, registry, control, retrieval, null, mock(EmbeddingInstanceReadiness.class),
                    executor, new SearchResponseEncoder(new ObjectMapper(), limits), limits);
            service.topicResponse(7, () -> new TopicRetrievalQuery(9, UUID.randomUUID(), "question", 50, 8, topic));
            verify(retrieval).retrieveTopic("question", null, permission, 50, topic);
            var mapper = mock(SearchMapper.class);
            var transaction = mock(SearchTransaction.class);
            when(transaction.execute(any())).thenAnswer(call -> ((Supplier<?>) call.getArgument(0)).get());
            when(control.lockShared()).thenReturn(active);
            var oldQuery = mock(PreparedEmbeddingQuery.class);
            when(oldQuery.matches(active)).thenReturn(false);
            new QueryRetrievalService(control, mapper, transaction, new SearchMetrics(null))
                    .retrieveTopic("question", oldQuery, permission, 50, topic);
            verify(mapper).topicSearch(eq("question"), isNull(), eq(List.of(99L)), eq(List.of("1:7")), eq((short) 2), eq(50),
                    isNull(), any(), any(), eq(topic));
        }
    }

    @Test
    void retrievalKeepsIndependentScopeDuringBm25AndRerankFallbackAndReturnsExactIdentity() throws Exception {
        var config = SearchExecutionProperties.defaults();
        try (var executor = new SearchExecutor(config, new SearchAdmission(config))) {
            var permissions = mock(PermissionService.class);
            var permission = PermissionScope.of(7, (short) 2, List.of(99L), List.of("1:7"));
            when(permissions.resolve(7, "view")).thenReturn(permission);
            var control = mock(EmbeddingControlService.class);
            var inactive = new EmbeddingControl("UNINITIALIZED", null, null, null, null, 1, null);
            when(control.current()).thenReturn(inactive);
            when(control.lockShared()).thenReturn(inactive);
            var mapper = mock(SearchMapper.class);
            var transaction = mock(SearchTransaction.class);
            when(transaction.execute(any())).thenAnswer(call -> ((Supplier<?>) call.getArgument(0)).get());
            var retrieval = new QueryRetrievalService(control, mapper, transaction, new SearchMetrics(null));
            var topic = TopicSearchScope.from(new TopicScope(TopicScopeType.SPACES, List.of(1L, 2L)));
            var hit = new ChunkHit(3L, 11L, 101L, 1, "title", 1L, (short) 1, 0, "content", null,
                    null, null, null, null, null, null, null, 0.1);
            when(mapper.topicSearch(eq("question"), isNull(), eq(List.of(99L)), eq(List.of("1:7")), eq((short) 2), eq(50),
                    isNull(), any(), any(), eq(topic))).thenReturn(List.of(hit));
            var rerank = mock(RerankClient.class);
            when(rerank.rerank(any(), any(), anyInt())).thenAnswer(call -> {
                assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
                throw new SearchStageFailure(SearchStageFailure.Reason.UPSTREAM);
            });
            var limits = SearchLimitsProperties.defaults();
            var service = new SearchService(permissions, mock(EmbeddingClientRegistry.class), control, retrieval, rerank,
                    mock(EmbeddingInstanceReadiness.class), executor, new SearchResponseEncoder(new ObjectMapper(), limits), limits);
            UUID turn = UUID.randomUUID();
            var response = TopicProtocolJson.mapper().readValue(service.topicResponse(7,
                    () -> new TopicRetrievalQuery(Long.MAX_VALUE, turn, "question", 50, 8, topic)), TopicProtocol.Retrieval.class);
            assertThat(response.conversationId()).isEqualTo(Long.MAX_VALUE);
            assertThat(response.scopeDigest()).isEqualTo(topic.scopeDigest());
            assertThat(response.turnId()).isEqualTo(turn);
            assertThat(response.hits().getFirst().versionId()).isEqualTo(101);
            verify(mapper, never()).hybridSearch(any(), any(), any(), any(), anyShort(), anyInt(), any());
            verify(mapper, never()).filteredSearch(any(), any(), any(), any(), anyShort(), anyInt(), any(), any(), any());
            assertThatThrownBy(() -> retrieval.retrieveTopic("question", null, permission, 50, null))
                    .isInstanceOf(IllegalArgumentException.class);
        }
    }

    @Test
    void authorizationFailureCannotReachEmbeddingAndEmptyPermissionRetainsProtocol() throws Exception {
        var config = SearchExecutionProperties.defaults();
        try (var executor = new SearchExecutor(config, new SearchAdmission(config))) {
            var permissions = mock(PermissionService.class);
            when(permissions.resolve(7, "view")).thenReturn(PermissionScope.denyAll(7));
            var control = mock(EmbeddingControlService.class);
            var registry = mock(EmbeddingClientRegistry.class);
            var retrieval = mock(QueryRetrievalService.class);
            var limits = SearchLimitsProperties.defaults();
            var service = new SearchService(permissions, registry, control, retrieval, null,
                    mock(EmbeddingInstanceReadiness.class), executor, new SearchResponseEncoder(new ObjectMapper(), limits), limits);
            assertThatThrownBy(() -> service.topicResponse(7, () -> {
                throw new SearchFailure(SearchFailure.Kind.DEPENDENCY);
            })).isInstanceOf(SearchFailure.class);
            var topic = TopicSearchScope.from(new TopicScope(TopicScopeType.DOCUMENTS, List.of(11L)));
            var response = TopicProtocolJson.mapper().readValue(service.topicResponse(7,
                    () -> new TopicRetrievalQuery(9, UUID.randomUUID(), "question", 50, 8, topic)), TopicProtocol.Retrieval.class);
            assertThat(response.hits()).isEmpty();
            assertThat(response.scopeDigest()).isEqualTo(topic.scopeDigest());
            verifyNoInteractions(control, registry, retrieval);
            assertThatThrownBy(() -> new TopicSearchScope(topic.type(), List.of(), topic.scopeDigest())).isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(() -> new TopicSearchScope(topic.type(), List.of(12L), topic.scopeDigest())).isInstanceOf(IllegalArgumentException.class);
        }
    }

    @Test
    void entireInternalEnvelopeCountsTowardResponseLimit() {
        var limits = new SearchLimitsProperties(8000, 128, 128, 128, 128, 32);
        var result = new TopicProtocol.Retrieval(TopicProtocol.VERSION, 9, UUID.randomUUID(), "a".repeat(64), List.of());
        assertThatThrownBy(() -> new SearchResponseEncoder(new ObjectMapper(), limits).encodeProtocol(result))
                .isInstanceOfSatisfying(SearchFailure.class,
                        failure -> assertThat(failure.kind()).isEqualTo(SearchFailure.Kind.RESPONSE_TOO_LARGE));
    }
}
