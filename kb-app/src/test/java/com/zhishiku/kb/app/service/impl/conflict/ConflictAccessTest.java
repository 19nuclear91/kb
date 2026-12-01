package com.zhishiku.kb.app.service.impl.conflict;

import com.zhishiku.kb.app.auth.service.EpochSessionService;
import com.zhishiku.kb.app.auth.service.PermissionService;
import com.zhishiku.kb.app.document.applicability.mapper.ApplicabilityMapper;
import com.zhishiku.kb.app.document.applicability.model.ApplicabilityRow;
import com.zhishiku.kb.app.document.applicability.model.UntilKind;
import com.zhishiku.kb.app.document.metadata.service.MetadataAccess;
import com.zhishiku.kb.app.document.metadata.service.MetadataException;
import com.zhishiku.kb.app.document.model.DocumentSummary;
import com.zhishiku.kb.app.document.service.DocumentVersionAccessService;
import com.zhishiku.kb.app.enums.conflict.ConflictErrorCode;
import com.zhishiku.kb.app.mapper.conflict.KnowledgeConflictMapper;
import com.zhishiku.kb.common.conversation.SourceKey;
import com.zhishiku.kb.common.enums.conflict.ConflictSourceRole;
import com.zhishiku.kb.common.review.VersionAccessPurpose;
import com.zhishiku.kb.common.security.IdentityException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mybatis.spring.SqlSessionTemplate;

import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ConflictAccessTest {
    private final EpochSessionService sessions = mock(EpochSessionService.class);
    private final PermissionService permissions = mock(PermissionService.class);
    private final MetadataAccess metadata = mock(MetadataAccess.class);
    private final DocumentVersionAccessService versions = mock(DocumentVersionAccessService.class);
    private final ApplicabilityMapper applicability = mock(ApplicabilityMapper.class);
    private final KnowledgeConflictMapper checks = mock(KnowledgeConflictMapper.class);
    private final SqlSessionTemplate sqlSession = mock(SqlSessionTemplate.class);
    private final PermissionService.PrincipalHandle principal = mock(PermissionService.PrincipalHandle.class);
    private ConflictAccess access;

    @BeforeEach
    void setUp() {
        when(sessions.check("session")).thenReturn(new EpochSessionService.Session(41, 9,
                EpochSessionService.Method.SSO, false));
        when(permissions.principalOf(41)).thenReturn(principal);
        access = new ConflictAccess(sessions, permissions, metadata, versions, applicability, checks, sqlSession);
    }

    @Test
    void invalidOrRevokedIdentityStopsBeforeResourceAuthorization() {
        when(sessions.check("session")).thenThrow(IdentityException.unauthorized("private"));

        assertFailure(ConflictErrorCode.IDENTITY_INVALID, 401,
                () -> access.authorizeCreate("session", source(11, 101, 0), List.of(source(22, 202, 0))));

        verify(permissions, never()).principalOf(41);
        verify(metadata, never()).document(eq(principal), eq(11L), eq(true));
    }

    @Test
    void disabledPrincipalAndMandatoryPasswordChangeStopCreation() {
        doThrow(IdentityException.disabled("private")).when(principal).requireEnabled();
        assertFailure(ConflictErrorCode.IDENTITY_INVALID, 403,
                () -> access.authorizeCreate("session", source(11, 101, 0), List.of(source(22, 202, 0))));

        doNothing().when(principal).requireEnabled();
        when(sessions.check("session")).thenReturn(new EpochSessionService.Session(41, 9,
                EpochSessionService.Method.SSO, true));
        assertFailure(ConflictErrorCode.IDENTITY_INVALID, 403,
                () -> access.authorizeCreate("session", source(11, 101, 0), List.of(source(22, 202, 0))));
        verify(metadata, never()).document(eq(principal), eq(11L), eq(true));
    }

    @Test
    void mainDocumentRequiresViewAndEditWhileAReferenceRequiresViewOnly() {
        when(metadata.document(principal, 11, true))
                .thenThrow(new MetadataException(MetadataException.Reason.FORBIDDEN));

        assertFailure(ConflictErrorCode.FORBIDDEN_OR_NOT_FOUND, 403,
                () -> access.authorizeCreate("session", source(11, 101, 0), List.of(source(22, 202, 0))));

        doReturn(document(1, 101)).when(metadata).document(principal, 11, true);
        allowVisibleVersions(11, 101);
        allowApplicability(11, 101, 0);
        when(metadata.document(principal, 22, false))
                .thenThrow(new MetadataException(MetadataException.Reason.NOT_FOUND));
        assertFailure(ConflictErrorCode.FORBIDDEN_OR_NOT_FOUND, 404,
                () -> access.authorizeCreate("session", source(11, 101, 0), List.of(source(22, 202, 0))));
        verify(versions, never()).visible(eq(principal), eq(Set.of(new SourceKey(22, 202))),
                eq(VersionAccessPurpose.CONFLICT_SOURCE));
    }

    @Test
    void rejectsUnreadableReferenceAndNeverUsesManageAsAReadGrant() {
        allowDocument(11, true, 1, 101);
        allowDocument(22, false, 2, 202);
        when(versions.visible(principal, Set.of(new SourceKey(11, 101)), VersionAccessPurpose.CONFLICT_SOURCE))
                .thenReturn(Set.of(new SourceKey(11, 101)));
        when(versions.visible(principal, Set.of(new SourceKey(22, 202)), VersionAccessPurpose.CONFLICT_SOURCE))
                .thenReturn(Set.of());
        allowApplicability(11, 101, 0);

        assertFailure(ConflictErrorCode.SOURCE_UNAVAILABLE, 409,
                () -> access.authorizeCreate("session", source(11, 101, 0), List.of(source(22, 202, 0))));

        verify(metadata).document(principal, 22, false);
        verify(applicability, never()).get(22, 202);
    }

    @Test
    void allowsReadableCrossSpaceSourceAfterRelocationAndUsesItsCurrentSpace() {
        allowDocument(11, true, 1, 101);
        allowDocument(22, false, 2, 202);
        allowVisibleVersions(11, 101);
        allowVisibleVersions(22, 202);
        allowApplicability(11, 101, 0);
        allowApplicability(22, 202, 4);

        var first = access.authorizeCreate("session", source(11, 101, 0), List.of(source(22, 202, 4)));
        assertThat(first).extracting(ConflictAccess.AuthorizedSource::currentSpaceId)
                .containsExactly(1L, 2L);
        assertThat(first.get(0).role()).isEqualTo(ConflictSourceRole.MAIN);
        assertThat(first.get(1).role()).isEqualTo(ConflictSourceRole.REFERENCE);

        when(metadata.document(principal, 22, false)).thenReturn(document(3, 202));
        var afterMove = access.authorizeCreate("session", source(11, 101, 0), List.of(source(22, 202, 4)));

        assertThat(afterMove.get(1).documentId()).isEqualTo(22);
        assertThat(afterMove.get(1).versionId()).isEqualTo(202);
        assertThat(afterMove.get(1).currentSpaceId()).isEqualTo(3);
    }

    @Test
    void rejectsHistoricalVersionsAndCorrectedApplicabilityDeclarations() {
        allowDocument(11, true, 1, 111);
        assertFailure(ConflictErrorCode.SOURCE_CHANGED, 409,
                () -> access.authorizeCreate("session", source(11, 101, 0), List.of(source(22, 202, 0))));

        allowDocument(11, true, 1, 101);
        allowVisibleVersions(11, 101);
        allowDocument(22, false, 2, 202);
        allowVisibleVersions(22, 202);
        allowApplicability(11, 101, 0);
        allowApplicability(22, 202, 5);
        assertFailure(ConflictErrorCode.SOURCE_CHANGED, 409,
                () -> access.authorizeCreate("session", source(11, 101, 0), List.of(source(22, 202, 4))));
    }

    @Test
    void reportsWhenVisibleDocumentHasNoCurrentPublishedVersion() {
        var noPublishedVersion = new DocumentSummary();
        noPublishedVersion.setId(11L);
        noPublishedVersion.setSpaceId(1L);
        when(metadata.document(principal, 11, true)).thenReturn(new MetadataAccess.Editable(41, noPublishedVersion));

        assertFailure(ConflictErrorCode.NO_PUBLISHED_VERSION, 409,
                () -> access.authorizeCreate("session", source(11, 101, 0), List.of(source(22, 202, 0))));

        verify(versions, never()).visible(eq(principal), eq(Set.of(new SourceKey(11, 101))),
                eq(VersionAccessPurpose.CONFLICT_SOURCE));
    }

    @Test
    void ownerCheckIsScopedToTheCurrentIdentityAndHidesOtherUsersTasks() {
        when(checks.ownerExists(73, 41)).thenReturn(false);
        assertFailure(ConflictErrorCode.FORBIDDEN_OR_NOT_FOUND, 404,
                () -> access.requireOwner("session", 73));

        when(checks.ownerExists(73, 41)).thenReturn(true);
        assertThat(access.requireOwner("session", 73).userId()).isEqualTo(41);
        verify(checks, times(2)).ownerExists(73, 41);
    }

    @Test
    void rejectsSelfComparisonDuplicateReferencesAndEmptyOrOversizedSets() {
        assertFailure(ConflictErrorCode.SELF_REFERENCE, 400,
                () -> access.authorizeCreate("session", source(11, 101, 0), List.of(source(11, 101, 0))));
        assertFailure(ConflictErrorCode.DUPLICATE_REFERENCE, 400,
                () -> access.authorizeCreate("session", source(11, 101, 0),
                        List.of(source(22, 202, 0), source(22, 202, 0))));
        assertFailure(ConflictErrorCode.VALIDATION_FAILED, 400,
                () -> access.authorizeCreate("session", source(11, 101, 0), List.of()));
        assertFailure(ConflictErrorCode.REFERENCE_LIMIT_EXCEEDED, 400,
                () -> access.authorizeCreate("session", source(11, 101, 0), List.of(source(22, 202, 0),
                        source(23, 203, 0), source(24, 204, 0), source(25, 205, 0), source(26, 206, 0),
                        source(27, 207, 0))));
    }

    private void allowDocument(long documentId, boolean edit, long spaceId, long versionId) {
        when(metadata.document(principal, documentId, edit)).thenReturn(document(spaceId, versionId));
    }

    private void allowVisibleVersions(long documentId, long versionId) {
        SourceKey key = new SourceKey(documentId, versionId);
        when(versions.visible(principal, Set.of(key), VersionAccessPurpose.CONFLICT_SOURCE)).thenReturn(Set.of(key));
    }

    private void allowApplicability(long documentId, long versionId, long revision) {
        when(applicability.get(documentId, versionId)).thenReturn(new ApplicabilityRow(documentId, versionId,
                null, UntilKind.UNDECLARED, null, revision, false, null, true));
    }

    private static MetadataAccess.Editable document(long spaceId, long versionId) {
        var summary = new DocumentSummary();
        summary.setId(1L);
        summary.setSpaceId(spaceId);
        summary.setCurrentVersionId(versionId);
        return new MetadataAccess.Editable(41, summary);
    }

    private static ConflictAccess.SourceRequest source(long documentId, long versionId, long revision) {
        return new ConflictAccess.SourceRequest(documentId, versionId, revision);
    }

    private static void assertFailure(ConflictErrorCode code, int status, Runnable action) {
        assertThatThrownBy(action::run).isInstanceOfSatisfying(ConflictAccessFailure.class, error -> {
            assertThat(error.errorCode()).isEqualTo(code);
            assertThat(error.httpStatus()).isEqualTo(status);
            assertThat(error.getMessage()).doesNotContain("session", "文档");
        });
    }
}
