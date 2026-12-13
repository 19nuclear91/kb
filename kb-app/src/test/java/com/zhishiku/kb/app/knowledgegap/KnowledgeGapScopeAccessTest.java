package com.zhishiku.kb.app.knowledgegap;

import com.zhishiku.kb.app.auth.mapper.PermissionMapper;
import com.zhishiku.kb.app.auth.mapper.RolePermissionMapper;
import com.zhishiku.kb.app.auth.service.PermissionService;
import com.zhishiku.kb.app.document.service.DocumentScopeQueryService;
import com.zhishiku.kb.app.knowledgegap.model.KnowledgeGapCategory;
import com.zhishiku.kb.app.knowledgegap.model.KnowledgeGapInputs;
import com.zhishiku.kb.app.knowledgegap.model.KnowledgeGapSource;
import com.zhishiku.kb.app.knowledgegap.service.KnowledgeGapScopeAccess;
import com.zhishiku.kb.app.space.service.SpaceQueryService;
import com.zhishiku.kb.app.query.QueryException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** 创建范围由 space/document service 契约核验；测试使用进程内替身。 */
class KnowledgeGapScopeAccessTest {
    private static final long SPACE_ID = 9007199254740993L;
    private static final long DOCUMENT_ID = 9007199254740995L;

    private SpaceQueryService spaces;
    private DocumentScopeQueryService documents;
    private KnowledgeGapScopeAccess scopes;
    private PermissionService.PrincipalHandle actor;

    @BeforeEach
    void setUp() {
        var identities = mock(PermissionMapper.class);
        when(identities.findClearanceLevel(17L)).thenReturn((short) 2);
        actor = new PermissionService(identities, null, mock(RolePermissionMapper.class)).principalOf(17L);
        spaces = mock(SpaceQueryService.class);
        documents = mock(DocumentScopeQueryService.class);
        scopes = new KnowledgeGapScopeAccess(spaces, documents);
    }

    @Test
    void unboundProblemKeepsExistingPathWithoutResourceChecks() {
        clearInvocations(spaces, documents);
        scopes.requireReadableScope(actor, creation(null, null));

        verifyNoInteractions(spaces, documents);
    }

    @Test
    void explicitReadableSpaceAndSameSpaceDocumentAreCheckedWithExactIds() {
        scopes.requireReadableScope(actor, creation(SPACE_ID, DOCUMENT_ID));

        verify(spaces).lockReadableUnarchived(actor, SPACE_ID);
        verify(documents).requireReadableInSpace(actor, SPACE_ID, DOCUMENT_ID);
    }

    @Test
    void inaccessibleSpaceStopsBeforeCheckingDocument() {
        doThrow(new QueryException(404, "空间不存在或当前不可访问"))
                .when(spaces).lockReadableUnarchived(actor, SPACE_ID);

        assertThatThrownBy(() -> scopes.requireReadableScope(actor, creation(SPACE_ID, DOCUMENT_ID)))
                .isInstanceOfSatisfying(QueryException.class, failure -> assertThat(failure.status()).isEqualTo(404));
        verify(documents, never()).requireReadableInSpace(actor, SPACE_ID, DOCUMENT_ID);
    }

    @Test
    void unreadableOrCrossSpaceDocumentIsRejectedByDocumentService() {
        doThrow(new QueryException(404, "文档不存在或当前不可访问"))
                .when(documents).requireReadableInSpace(actor, SPACE_ID, DOCUMENT_ID);

        assertThatThrownBy(() -> scopes.requireReadableScope(actor, creation(SPACE_ID, DOCUMENT_ID)))
                .isInstanceOfSatisfying(QueryException.class, failure -> assertThat(failure.status()).isEqualTo(404));
    }

    private static KnowledgeGapInputs.Creation creation(Long spaceId, Long documentId) {
        return new KnowledgeGapInputs.Creation(KnowledgeGapCategory.OTHER, "明确分享的问题",
                KnowledgeGapSource.MANUAL, true, spaceId, documentId);
    }
}
