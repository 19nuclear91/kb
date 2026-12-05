package com.zhishiku.kb.app.search.service;

import com.zhishiku.kb.app.embedding.service.EmbeddingControlService;
import com.zhishiku.kb.app.document.metadata.model.DocumentFileTypes;
import com.zhishiku.kb.app.search.execution.SearchBudget;
import com.zhishiku.kb.app.search.execution.SearchMetrics;
import com.zhishiku.kb.app.search.execution.SearchStageFailure;
import com.zhishiku.kb.app.search.execution.SearchTransaction;
import com.zhishiku.kb.app.search.mapper.SearchMapper;
import com.zhishiku.kb.app.search.model.ChunkHit;
import com.zhishiku.kb.app.search.model.SearchFilters;
import com.zhishiku.kb.app.domain.dto.topic.TopicSearchScope;
import com.zhishiku.kb.common.embedding.EmbeddingMath;
import com.zhishiku.kb.common.embedding.PreparedEmbeddingQuery;
import com.zhishiku.kb.common.security.PermissionScope;
import org.springframework.stereotype.Service;

import java.util.List;

@Service
public class QueryRetrievalService {
    private final EmbeddingControlService control;
    private final SearchMapper mapper;
    private final SearchTransaction transaction;
    private final SearchMetrics metrics;

    public QueryRetrievalService(EmbeddingControlService control, SearchMapper mapper, SearchTransaction transaction,
                                 SearchMetrics metrics) {
        this.control = control;
        this.mapper = mapper;
        this.transaction = transaction;
        this.metrics = metrics;
    }

    public List<ChunkHit> retrieve(String text, PreparedEmbeddingQuery query, PermissionScope scope, int candidates) {
        return retrieve(text, query, scope, candidates, SearchFilters.empty());
    }

    public List<ChunkHit> retrieve(String text, PreparedEmbeddingQuery query, PermissionScope scope, int candidates,
                                    SearchFilters filters) {
        return retrieve(text, query, scope, candidates, filters, null);
    }

    public List<ChunkHit> retrieveTopic(String text, PreparedEmbeddingQuery query, PermissionScope scope, int candidates,
                                      TopicSearchScope topic) {
        if (topic == null) {
            throw new IllegalArgumentException("专题范围缺失");
        }
        return retrieve(text, query, scope, candidates, SearchFilters.empty(), topic);
    }

    private List<ChunkHit> retrieve(String text, PreparedEmbeddingQuery query, PermissionScope scope, int candidates,
                                   SearchFilters filters, TopicSearchScope topic) {
        return transaction.execute(() -> {
            var current = control.lockShared();
            boolean useVector = query != null && query.matches(current);
            if (query != null && !useVector) {
                metrics.degradation(SearchBudget.Stage.RETRIEVAL, SearchStageFailure.Reason.PROFILE_UNAVAILABLE);
            }
            String vector = useVector ? EmbeddingMath.toPgVector(query.result().vector(0)) : null;
            String profileId = useVector ? query.result().profileId() : null;
            if (topic != null) {
                return List.copyOf(mapper.topicSearch(text, vector, scope.visibleSpaceIdList(), List.of(scope.principalKeys()),
                        scope.clearanceLevel(), candidates, profileId, filters, DocumentFileTypes.RULES, topic));
            }
            return List.copyOf(filters.restricted()
                    ? mapper.filteredSearch(text, vector, scope.visibleSpaceIdList(), List.of(scope.principalKeys()),
                            scope.clearanceLevel(), candidates, profileId, filters, DocumentFileTypes.RULES)
                    : mapper.hybridSearch(text, vector, scope.visibleSpaceIdList(), List.of(scope.principalKeys()),
                            scope.clearanceLevel(), candidates, profileId));
        });
    }
}
