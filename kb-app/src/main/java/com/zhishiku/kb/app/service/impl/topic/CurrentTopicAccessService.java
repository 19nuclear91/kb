package com.zhishiku.kb.app.service.impl.topic;

import com.zhishiku.kb.app.auth.service.PermissionService;
import com.zhishiku.kb.app.domain.dto.topic.TopicCandidateRow;
import com.zhishiku.kb.app.domain.vo.topic.TopicViews;
import com.zhishiku.kb.app.document.service.DocumentVersionAccessService;
import com.zhishiku.kb.app.enums.topic.TopicError;
import com.zhishiku.kb.app.mapper.topic.TopicResourceMapper;
import com.zhishiku.kb.app.service.topic.TopicAccessService;
import com.zhishiku.kb.app.service.topic.TopicFailure;
import com.zhishiku.kb.common.conversation.SourceKey;
import com.zhishiku.kb.common.domain.dto.topic.TopicScope;
import com.zhishiku.kb.common.enums.topic.TopicScopeType;
import com.zhishiku.kb.common.security.PermissionScope;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** 当前名称、检索选择资格和历史依赖资格分别判定。 */
@Service
@RequiredArgsConstructor
public class CurrentTopicAccessService implements TopicAccessService {
    private final TopicResourceMapper mapper;
    private final PermissionService permissions;
    private final DocumentVersionAccessService versions;

    @Override
    @Transactional(readOnly = true, timeout = 5)
    public void requireSelectable(PermissionService.PrincipalHandle handle, TopicScope topic) {
        try {
            var scope = permissions.resolve(handle, PermissionService.PERM_VIEW);
            var rows = checked(selectable(topic, scope), topic);
            if (rows.size() != topic.ids().size()) {
                throw new TopicFailure(TopicError.UNAVAILABLE_TARGET);
            }
        } catch (DataAccessException failure) {
            throw unavailable();
        }
    }

    @Override
    @Transactional(readOnly = true, timeout = 5)
    public List<TopicViews.Member> members(PermissionService.PrincipalHandle handle, TopicScope topic) {
        try {
            var scope = permissions.resolve(handle, PermissionService.PERM_VIEW);
            var rows = checked(topic.type() == TopicScopeType.SPACES ? selectable(topic, scope)
                    : mapper.documentNames(topic.ids(), scope.visibleSpaceIdList(), List.of(scope.principalKeys()),
                    scope.clearanceLevel()), topic);
            var result = new ArrayList<TopicViews.Member>();
            for (int ordinal = 0; ordinal < topic.ids().size(); ordinal++) {
                var row = rows.get(topic.ids().get(ordinal));
                result.add(row == null ? new TopicViews.Member(ordinal, "UNAVAILABLE", null, null)
                        : new TopicViews.Member(ordinal, "AVAILABLE", Long.toString(row.id()), row.label()));
            }
            return List.copyOf(result);
        } catch (DataAccessException failure) {
            throw unavailable();
        }
    }

    @Override
    @Transactional(readOnly = true, timeout = 5)
    public Set<SourceKey> eligible(PermissionService.PrincipalHandle handle, TopicScope topic, Set<SourceKey> sources) {
        if (topic == null || sources == null || sources.size() > 32 * 1024) {
            throw unavailable();
        }
        if (sources.isEmpty()) {
            return Set.of();
        }
        try {
            var result = new HashSet<SourceKey>();
            var ordered = sources.stream().sorted().toList();
            for (int start = 0; start < ordered.size(); start += 1024) {
                var batch = ordered.subList(start, Math.min(start + 1024, ordered.size()));
                var members = mapper.inScope(topic, batch);
                if (members == null || !batch.containsAll(members) || new HashSet<>(members).size() != members.size()) {
                    throw unavailable();
                }
                result.addAll(versions.visible(handle, Set.copyOf(members)));
            }
            return Set.copyOf(result);
        } catch (DataAccessException failure) {
            throw unavailable();
        }
    }

    private List<TopicCandidateRow> selectable(TopicScope topic, PermissionScope scope) {
        return mapper.candidates(topic.type(), topic.ids(), null, null, topic.ids().size() + 1,
                scope.visibleSpaceIdList(), List.of(scope.principalKeys()), scope.clearanceLevel());
    }

    private Map<Long, TopicCandidateRow> checked(List<TopicCandidateRow> rows, TopicScope topic) {
        if (rows == null || rows.size() > topic.ids().size()) {
            throw unavailable();
        }
        var result = new HashMap<Long, TopicCandidateRow>();
        for (var row : rows) {
            if (row == null || row.label() == null || !topic.ids().contains(row.id()) || result.put(row.id(), row) != null) {
                throw unavailable();
            }
        }
        return result;
    }

    private TopicFailure unavailable() {
        return new TopicFailure(TopicError.TOPIC_UNAVAILABLE);
    }
}
