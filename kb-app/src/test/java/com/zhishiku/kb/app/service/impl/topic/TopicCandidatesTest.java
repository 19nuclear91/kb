package com.zhishiku.kb.app.service.impl.topic;

import com.zhishiku.kb.app.domain.dto.topic.TopicCandidateRow;
import com.zhishiku.kb.app.domain.req.topic.TopicRequests;
import com.zhishiku.kb.app.query.QueryException;
import com.zhishiku.kb.app.search.config.SearchExecutionProperties;
import com.zhishiku.kb.app.search.model.SearchFailure;
import com.zhishiku.kb.common.enums.topic.TopicScopeType;
import com.zhishiku.kb.common.security.PermissionScope;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.concurrent.CountDownLatch;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyShort;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class TopicCandidatesTest {
    @Test
    void literalSearchLimitPlusOneAndCursorBindOwnerPurposeAndEveryFilter() {
        try (var f = new TopicWorkspaceFixture()) {
            when(f.resources.candidates(any(), isNull(), any(), isNull(), anyInt(), any(), any(), anyShort()))
                    .thenReturn(List.of(new TopicCandidateRow(11, "first", "space"), new TopicCandidateRow(12, "second", "space")));
            var query = new TopicRequests.Candidates("%_", 1, null);
            var first = f.service.candidates(7, TopicScopeType.DOCUMENTS, query);
            assertThat(first.items()).hasSize(1);
            assertThat(first.hasMore()).isTrue();
            verify(f.resources).candidates(TopicScopeType.DOCUMENTS, null, "%\\%\\_%", null, 2, List.of(99L), List.of("1:7"), (short) 2);
            String cursor = first.nextCursor();
            for (var mismatch : List.of(new TopicRequests.Candidates("changed", 1, cursor), new TopicRequests.Candidates("%_", 2, cursor))) {
                assertThatThrownBy(() -> f.service.candidates(7, TopicScopeType.DOCUMENTS, mismatch)).isInstanceOf(QueryException.class);
            }
            var next = new TopicRequests.Candidates("%_", 1, cursor);
            assertThatThrownBy(() -> f.service.candidates(8, TopicScopeType.DOCUMENTS, next)).isInstanceOf(QueryException.class);
            assertThatThrownBy(() -> f.service.candidates(7, TopicScopeType.SPACES, next)).isInstanceOf(QueryException.class);
            when(f.permissions.resolve(f.handle, "view")).thenReturn(PermissionScope.denyAll(7));
            assertThat(f.service.candidates(7, TopicScopeType.DOCUMENTS, next).items()).isEmpty();
            verify(f.resources).candidates(TopicScopeType.DOCUMENTS, null, "%\\%\\_%", 11L, 2, List.of(), List.of(), (short) 0);
        }
    }

    @Test
    void topicDirectorySharesSearchDeadlineAndUserInstanceCapacity() {
        var config = new SearchExecutionProperties(1000, 100, 100, 100, 100, 1, 1, 1);
        var release = new CountDownLatch(1);
        try (var f = new TopicWorkspaceFixture(config)) {
            when(f.resources.candidates(any(), isNull(), isNull(), isNull(), anyInt(), any(), any(), anyShort())).thenAnswer(call -> {
                while (release.getCount() > 0) {
                    try {
                        release.await();
                    } catch (InterruptedException ignored) {
                        // 人工延迟退出来核对共享容量，不执行外部操作。
                    }
                }
                return List.of();
            });
            assertThatThrownBy(() -> f.service.candidates(7, TopicScopeType.SPACES, new TopicRequests.Candidates("", 20, null)))
                    .isInstanceOfSatisfying(SearchFailure.class, failure -> assertThat(failure.kind()).isEqualTo(SearchFailure.Kind.TIMEOUT));
            assertThatThrownBy(() -> f.executor.execute(7, execution -> "new"))
                    .isInstanceOfSatisfying(SearchFailure.class, failure -> assertThat(failure.status()).isEqualTo(429));
            assertThatThrownBy(() -> f.executor.execute(8, execution -> "new"))
                    .isInstanceOfSatisfying(SearchFailure.class, failure -> assertThat(failure.status()).isEqualTo(503));
            release.countDown();
        } finally {
            release.countDown();
        }
    }
}
