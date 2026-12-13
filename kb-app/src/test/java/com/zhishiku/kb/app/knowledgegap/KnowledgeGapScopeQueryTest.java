package com.zhishiku.kb.app.knowledgegap;

import com.zhishiku.kb.app.auth.mapper.PermissionMapper;
import com.zhishiku.kb.app.auth.mapper.RolePermissionMapper;
import com.zhishiku.kb.app.auth.service.PermissionService;
import com.zhishiku.kb.app.document.model.DocumentSummary;
import com.zhishiku.kb.app.document.service.DocumentScopeQueryService;
import com.zhishiku.kb.app.knowledgegap.model.KnowledgeGapInputs;
import com.zhishiku.kb.app.knowledgegap.model.KnowledgeGapScopeViews;
import com.zhishiku.kb.app.knowledgegap.service.KnowledgeGapScopeQueryService;
import com.zhishiku.kb.app.query.QueryCursor;
import com.zhishiku.kb.app.query.QueryException;
import com.zhishiku.kb.app.query.QueryParameters;
import com.zhishiku.kb.app.space.model.SpaceRecord;
import com.zhishiku.kb.app.space.service.SpaceQueryService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** 候选服务使用授权服务替身覆盖当前范围、游标和有界页语义。 */
class KnowledgeGapScopeQueryTest {
    private static final long USER_ID = 17L;
    private static final long SPACE_ID = 9007199254740993L;
    private static final long DOCUMENT_ID = 9007199254740995L;

    private PermissionService.PrincipalHandle actor;
    private SpaceQueryService spaces;
    private DocumentScopeQueryService documents;
    private KnowledgeGapScopeQueryService service;

    @BeforeEach
    void setUp() {
        var identities = mock(PermissionMapper.class);
        when(identities.findClearanceLevel(USER_ID)).thenReturn((short) 2);
        actor = new PermissionService(identities, null, mock(RolePermissionMapper.class)).principalOf(USER_ID);
        spaces = mock(SpaceQueryService.class);
        documents = mock(DocumentScopeQueryService.class);
        service = new KnowledgeGapScopeQueryService(spaces, documents);
    }

    @Test
    void spacesUseKeysetCursorAndReturnOnlyMinimalOptions() {
        when(spaces.readableCandidates(actor, "platform", null, 2))
                .thenReturn(List.of(space(SPACE_ID, "平台"), space(SPACE_ID + 1, "平台服务")));

        var first = service.spaces(actor, new KnowledgeGapInputs.Search(" platform ", 1, null));

        assertThat(first.items()).containsExactly(new KnowledgeGapScopeViews.SpaceOption(SPACE_ID, "平台"));
        assertThat(first.hasMore()).isTrue();
        assertThat(first.nextCursor()).isNotBlank();
        verify(spaces).readableCandidates(actor, "platform", null, 2);

        when(spaces.readableCandidates(actor, "platform", SPACE_ID, 2))
                .thenReturn(List.of(space(SPACE_ID + 1, "平台服务")));
        var next = service.spaces(actor, new KnowledgeGapInputs.Search("platform", 1, first.nextCursor()));
        assertThat(next.items()).containsExactly(new KnowledgeGapScopeViews.SpaceOption(SPACE_ID + 1, "平台服务"));
        assertThat(next.hasMore()).isFalse();
    }

    @Test
    void noReadableSpacesReturnsEmptyWithoutExposingOtherDirectories() {
        when(spaces.readableCandidates(actor, null, null, 21)).thenReturn(List.of());

        var page = service.spaces(actor, new KnowledgeGapInputs.Search(null, 20, null));

        assertThat(page.items()).isEmpty();
        assertThat(page.hasMore()).isFalse();
        verify(spaces).readableCandidates(actor, null, null, 21);
    }

    @Test
    void archivedOrUnexpectedSpaceRowsFailClosed() {
        var archived = space(SPACE_ID, "已归档");
        archived.setArchived(true);
        when(spaces.readableCandidates(actor, null, null, 21)).thenReturn(List.of(archived));

        assertThatThrownBy(() -> service.spaces(actor, new KnowledgeGapInputs.Search(null, 20, null)))
                .isInstanceOfSatisfying(QueryException.class, error -> assertThat(error.status()).isEqualTo(503));
    }

    @Test
    void documentCandidatesRemainInsideChosenSpaceAndPreserveLargeIds() {
        when(documents.candidates(actor, SPACE_ID, "policy", null, 2))
                .thenReturn(List.of(document(DOCUMENT_ID, SPACE_ID, "安全政策")));

        var page = service.documents(actor, SPACE_ID, new KnowledgeGapInputs.Search("policy", 1, null));

        assertThat(page.items()).containsExactly(new KnowledgeGapScopeViews.DocumentOption(DOCUMENT_ID, "安全政策"));
        assertThat(page.hasMore()).isFalse();
        verify(spaces).requireReadableUnarchived(actor, SPACE_ID);
        verify(documents).candidates(actor, SPACE_ID, "policy", null, 2);
    }

    @Test
    void permissionRevocationAndArchivedSpaceHideDocumentCandidates() {
        doThrow(new QueryException(404, "空间不存在或当前不可访问"))
                .when(spaces).requireReadableUnarchived(actor, SPACE_ID);

        assertInaccessible(() -> service.documents(actor, SPACE_ID, new KnowledgeGapInputs.Search(null, 20, null)));
        verify(documents, never()).candidates(any(), anyLong(), any(), any(), anyInt());
    }

    @Test
    void crossSpaceOrLateRelocatedRowsAreNotReturned() {
        when(documents.candidates(actor, SPACE_ID, null, null, 21))
                .thenReturn(List.of(document(DOCUMENT_ID, SPACE_ID + 1, "异空间文档")));

        assertThatThrownBy(() -> service.documents(actor, SPACE_ID, new KnowledgeGapInputs.Search(null, 20, null)))
                .isInstanceOfSatisfying(QueryException.class, error -> assertThat(error.status()).isEqualTo(503));
    }

    @Test
    void cursorIsBoundToActorSpaceAndSearchCondition() {
        var filters = QueryParameters.filters("actor", USER_ID, "spaceId", SPACE_ID, "nameQuery", "甲");
        String foreignCursor = QueryCursor.encode("knowledge-gap-scope-documents", filters, DOCUMENT_ID);

        assertThatThrownBy(() -> service.documents(actor, SPACE_ID,
                new KnowledgeGapInputs.Search("乙", 20, foreignCursor)))
                .isInstanceOfSatisfying(QueryException.class, error -> assertThat(error.status()).isEqualTo(400));
        verify(documents, never()).candidates(any(), anyLong(), any(), any(), anyInt());
    }

    private static SpaceRecord space(long id, String name) {
        var row = new SpaceRecord();
        row.setId(id);
        row.setName(name);
        row.setArchived(false);
        return row;
    }

    private static DocumentSummary document(long id, long spaceId, String title) {
        var row = new DocumentSummary();
        row.setId(id);
        row.setSpaceId(spaceId);
        row.setTitle(title);
        row.setStatus("published");
        row.setCurrentVersionId(id + 100);
        return row;
    }

    private static void assertInaccessible(Runnable action) {
        assertThatThrownBy(action::run).isInstanceOfSatisfying(QueryException.class,
                error -> assertThat(error.status()).isEqualTo(404));
    }
}
