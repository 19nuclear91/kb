package com.zhishiku.kb.app.knowledgegap.service;

import com.zhishiku.kb.app.auth.service.PermissionService;
import com.zhishiku.kb.app.document.model.DocumentSummary;
import com.zhishiku.kb.app.document.service.DocumentScopeQueryService;
import com.zhishiku.kb.app.knowledgegap.model.KnowledgeGapInputs;
import com.zhishiku.kb.app.knowledgegap.model.KnowledgeGapScopeViews;
import com.zhishiku.kb.app.query.QueryCursor;
import com.zhishiku.kb.app.query.QueryException;
import com.zhishiku.kb.app.query.QueryPage;
import com.zhishiku.kb.app.query.QueryParameters;
import com.zhishiku.kb.app.space.service.SpaceQueryService;
import com.zhishiku.kb.app.space.model.SpaceRecord;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Map;
import java.util.Objects;

/** 问题创建的可读范围候选；每次分页重新解析主体及当前 view 范围。 */
@Service
@Transactional(readOnly = true, timeout = 5)
public class KnowledgeGapScopeQueryService {
    private static final String SPACE_CURSOR_KIND = "knowledge-gap-scope-spaces";
    private static final String DOCUMENT_CURSOR_KIND = "knowledge-gap-scope-documents";

    private final SpaceQueryService spaces;
    private final DocumentScopeQueryService documents;

    public KnowledgeGapScopeQueryService(SpaceQueryService spaces, DocumentScopeQueryService documents) {
        this.spaces = spaces;
        this.documents = documents;
    }

    public QueryPage<KnowledgeGapScopeViews.SpaceOption> spaces(PermissionService.PrincipalHandle actor,
                                                                 KnowledgeGapInputs.Search input) {
        actor.requireEnabled();
        Map<String, Object> filters = QueryParameters.filters("actor", actor.userId(), "nameQuery", input.nameQuery());
        QueryCursor cursor = cursor(input.cursor(), SPACE_CURSOR_KIND, filters);
        List<SpaceRecord> rows = spaces.readableCandidates(actor, input.nameQuery(),
                cursor == null ? null : cursor.id(), input.limit() + 1);
        if (rows == null || rows.size() > input.limit() + 1) {
            throw unavailable();
        }
        long previousId = cursor == null ? 0 : cursor.id();
        for (SpaceRecord row : rows) {
            if (row == null || row.getId() == null || row.getId() <= previousId || row.getName() == null
                    || !Boolean.FALSE.equals(row.getArchived())) {
                throw unavailable();
            }
            previousId = row.getId();
        }
        List<KnowledgeGapScopeViews.SpaceOption> options = rows.stream()
                .map(row -> new KnowledgeGapScopeViews.SpaceOption(row.getId(), row.getName())).toList();
        return QueryPage.slice(options, input.limit(), option -> QueryCursor.encode(
                SPACE_CURSOR_KIND, filters, option.spaceId()));
    }

    public QueryPage<KnowledgeGapScopeViews.DocumentOption> documents(PermissionService.PrincipalHandle actor,
                                                                       long spaceId,
                                                                       KnowledgeGapInputs.Search input) {
        actor.requireEnabled();
        if (spaceId <= 0) {
            throw QueryException.invalid();
        }
        spaces.requireReadableUnarchived(actor, spaceId);
        Map<String, Object> filters = QueryParameters.filters("actor", actor.userId(), "spaceId", spaceId,
                "nameQuery", input.nameQuery());
        QueryCursor cursor = cursor(input.cursor(), DOCUMENT_CURSOR_KIND, filters);
        List<DocumentSummary> rows = documents.candidates(actor, spaceId, input.nameQuery(),
                cursor == null ? null : cursor.id(), input.limit() + 1);
        if (rows == null || rows.size() > input.limit() + 1) {
            throw unavailable();
        }
        long previousId = cursor == null ? 0 : cursor.id();
        for (DocumentSummary row : rows) {
            if (row == null || row.getId() == null || row.getId() <= previousId
                    || !Objects.equals(row.getSpaceId(), spaceId) || row.getTitle() == null
                    || row.getStatus() == null || row.getCurrentVersionId() == null
                    || "deleted".equals(row.getStatus()) || "archived".equals(row.getStatus())) {
                throw unavailable();
            }
            previousId = row.getId();
        }
        List<KnowledgeGapScopeViews.DocumentOption> options = rows.stream()
                .map(row -> new KnowledgeGapScopeViews.DocumentOption(row.getId(), row.getTitle())).toList();
        return QueryPage.slice(options, input.limit(), option -> QueryCursor.encode(
                DOCUMENT_CURSOR_KIND, filters, option.documentId()));
    }

    private static QueryCursor cursor(String token, String kind, Map<String, Object> filters) {
        QueryCursor cursor = QueryCursor.decode(token, kind);
        if (cursor != null) {
            cursor.verify(kind, filters);
        }
        return cursor;
    }

    private static QueryException unavailable() {
        return new QueryException(503, "范围候选暂不可用");
    }
}
