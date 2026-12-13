package com.zhishiku.kb.app.document.service;

import com.zhishiku.kb.app.auth.service.PermissionService;
import com.zhishiku.kb.app.document.mapper.DocumentMapper;
import com.zhishiku.kb.app.document.model.DocumentSummary;
import com.zhishiku.kb.app.query.QueryException;
import com.zhishiku.kb.app.query.QueryParameters;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.Arrays;
import java.util.List;
import java.util.Objects;

/** 为其他业务提供当前用户在固定空间内的受控文档候选及读取复核。 */
@Service
@Transactional(readOnly = true, timeout = 5)
public class DocumentScopeQueryService {
    private final DocumentMapper mapper;
    private final PermissionService permissions;

    public DocumentScopeQueryService(DocumentMapper mapper, PermissionService permissions) {
        this.mapper = mapper;
        this.permissions = permissions;
    }

    @Transactional(propagation = Propagation.MANDATORY, timeout = 5)
    public void requireReadableInSpace(PermissionService.PrincipalHandle actor, long spaceId, long documentId) {
        actor.requireEnabled();
        if (spaceId <= 0 || documentId <= 0) {
            throw QueryException.invalid();
        }
        var view = permissions.resolve(actor, PermissionService.PERM_VIEW);
        if (!view.visibleSpaceIdList().contains(spaceId)) {
            throw inaccessible();
        }
        Long actualSpaceId = mapper.findReadableSpace(documentId, view.visibleSpaceIdList(),
                Arrays.asList(view.principalKeys()), view.clearanceLevel());
        if (!Objects.equals(actualSpaceId, spaceId)) {
            throw inaccessible();
        }
    }

    public List<DocumentSummary> candidates(PermissionService.PrincipalHandle actor, long spaceId,
                                            String nameQuery, Long afterId, int fetch) {
        actor.requireEnabled();
        if (spaceId <= 0 || fetch < 1 || fetch > 101 || (afterId != null && afterId <= 0)) {
            throw QueryException.invalid();
        }
        if (nameQuery != null && (nameQuery.codePointCount(0, nameQuery.length()) > 128
                || nameQuery.codePoints().anyMatch(Character::isISOControl))) {
            throw QueryException.invalid();
        }
        var view = permissions.resolve(actor, PermissionService.PERM_VIEW);
        List<Long> readableSpaceIds = view.visibleSpaceIdList();
        if (!readableSpaceIds.contains(spaceId)) {
            throw inaccessible();
        }
        List<DocumentSummary> rows = mapper.scopeCandidates(spaceId, QueryParameters.like(nameQuery), afterId, fetch,
                readableSpaceIds, Arrays.asList(view.principalKeys()), view.clearanceLevel());
        if (rows == null || rows.size() > fetch) {
            throw unavailable();
        }
        long previousId = afterId == null ? 0 : afterId;
        for (DocumentSummary row : rows) {
            if (row == null || row.getId() == null || row.getId() <= previousId
                    || !Objects.equals(row.getSpaceId(), spaceId) || row.getTitle() == null
                    || row.getStatus() == null || row.getCurrentVersionId() == null
                    || "deleted".equals(row.getStatus()) || "archived".equals(row.getStatus())) {
                throw unavailable();
            }
            previousId = row.getId();
        }
        return List.copyOf(rows);
    }

    private static QueryException inaccessible() {
        return new QueryException(404, "文档不存在或当前不可访问");
    }

    private static QueryException unavailable() {
        return new QueryException(503, "文档候选暂不可用");
    }
}
