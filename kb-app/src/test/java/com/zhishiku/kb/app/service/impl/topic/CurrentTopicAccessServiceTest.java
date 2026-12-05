package com.zhishiku.kb.app.service.impl.topic;

import com.zhishiku.kb.app.auth.service.PermissionService;
import com.zhishiku.kb.app.domain.dto.topic.TopicCandidateRow;
import com.zhishiku.kb.app.document.service.DocumentVersionAccessService;
import com.zhishiku.kb.app.mapper.topic.TopicResourceMapper;
import com.zhishiku.kb.app.service.topic.TopicFailure;
import com.zhishiku.kb.common.conversation.SourceKey;
import com.zhishiku.kb.common.domain.dto.topic.TopicScope;
import com.zhishiku.kb.common.enums.topic.TopicScopeType;
import com.zhishiku.kb.common.security.PermissionScope;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessResourceFailureException;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyShort;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class CurrentTopicAccessServiceTest {
    private final TopicResourceMapper mapper = mock(TopicResourceMapper.class);
    private final PermissionService permissions = mock(PermissionService.class);
    private final DocumentVersionAccessService versions = mock(DocumentVersionAccessService.class);
    private final PermissionService.PrincipalHandle handle = mock(PermissionService.PrincipalHandle.class);
    private final CurrentTopicAccessService service = new CurrentTopicAccessService(mapper, permissions, versions);

    @Test
    void currentMembershipAndVersionPermissionIntersectWithoutExpandingSpaceIntoDocuments() {
        var space = new TopicScope(TopicScopeType.SPACES, List.of(1L, 2L));
        var fixed = new TopicScope(TopicScopeType.DOCUMENTS, List.of(11L));
        var places = new HashMap<>(java.util.Map.of(11L, 1L, 12L, 2L));
        var excluded = new HashSet<Long>();
        var readable = new HashSet<>(Set.of(new SourceKey(11, 101), new SourceKey(12, 102)));
        when(mapper.inScope(any(), any())).thenAnswer(call -> {
            TopicScope selected = call.getArgument(0);
            List<SourceKey> sources = call.getArgument(1);
            return sources.stream().filter(source -> !excluded.contains(source.documentId())
                    && selected.ids().contains(selected.type() == TopicScopeType.SPACES
                    ? places.get(source.documentId()) : source.documentId())).toList();
        });
        when(versions.visible(eq(handle), any())).thenAnswer(call -> {
            Set<SourceKey> sources = call.getArgument(1);
            return sources.stream().filter(readable::contains).collect(java.util.stream.Collectors.toSet());
        });
        assertThat(service.eligible(handle, space, readable)).hasSize(2);
        places.put(11L, 3L);
        assertThat(service.eligible(handle, space, readable)).containsExactly(new SourceKey(12, 102));
        assertThat(service.eligible(handle, fixed, readable)).containsExactly(new SourceKey(11, 101));
        places.put(11L, 2L);
        assertThat(service.eligible(handle, space, readable)).hasSize(2);
        places.put(13L, 1L);
        readable.add(new SourceKey(13, 103));
        assertThat(service.eligible(handle, space, readable)).hasSize(3);
        assertThat(service.eligible(handle, fixed, readable)).hasSize(1);
        // 模拟删除/归档的成员事实及升密/撤权的版本读取事实分别失效。
        excluded.add(11L);
        readable.remove(new SourceKey(12, 102));
        assertThat(service.eligible(handle, space, Set.of(new SourceKey(11, 101), new SourceKey(12, 102)))).isEmpty();
        verify(mapper).inScope(space, List.of(new SourceKey(11, 101), new SourceKey(12, 102), new SourceKey(13, 103)));
    }

    @Test
    void nameProjectionRetainsOnlyOrdinalForUnavailableItemsAndRecoversOnNewRead() {
        var scope = new TopicScope(TopicScopeType.DOCUMENTS, List.of(12L, 11L));
        when(permissions.resolve(handle, "view")).thenReturn(PermissionScope.of(7, (short) 2, List.of(99L), List.of("1:7")));
        when(mapper.documentNames(scope.ids(), List.of(99L), List.of("1:7"), (short) 2))
                .thenReturn(List.of(new TopicCandidateRow(11, "可读名称", null)),
                        List.of(new TopicCandidateRow(12, "恢复后的新名称", null), new TopicCandidateRow(11, "可读名称", null)));
        var first = service.members(handle, scope);
        assertThat(first.getFirst().ordinal()).isZero();
        assertThat(first.getFirst().status()).isEqualTo("UNAVAILABLE");
        assertThat(first.getFirst().id()).isNull();
        assertThat(first.getFirst().label()).isNull();
        assertThat(first.getLast().id()).isEqualTo("11");
        assertThat(service.members(handle, scope).getFirst().label()).isEqualTo("恢复后的新名称");
    }

    @Test
    void selectionUsesSeparatePermissionSpaceAndRejectsWholeMissingSelectionOrDependencyFailure() {
        var scope = new TopicScope(TopicScopeType.SPACES, List.of(1L, 2L));
        when(permissions.resolve(handle, "view")).thenReturn(PermissionScope.of(7, (short) 1, List.of(99L), List.of("1:7")));
        when(mapper.candidates(eq(scope.type()), eq(scope.ids()), isNull(), isNull(), anyInt(), any(), any(), anyShort()))
                .thenReturn(List.of(new TopicCandidateRow(1, "空间1", null)));
        assertThatThrownBy(() -> service.requireSelectable(handle, scope)).isInstanceOfSatisfying(TopicFailure.class,
                failure -> assertThat(failure.httpStatus()).isEqualTo(404));
        verify(mapper).candidates(scope.type(), scope.ids(), null, null, 3, List.of(99L), List.of("1:7"), (short) 1);
        when(mapper.inScope(any(), any())).thenThrow(new DataAccessResourceFailureException("private connection"));
        assertThatThrownBy(() -> service.eligible(handle, scope, Set.of(new SourceKey(11, 101))))
                .isInstanceOfSatisfying(TopicFailure.class, failure -> assertThat(failure.httpStatus()).isEqualTo(503));
    }
}
