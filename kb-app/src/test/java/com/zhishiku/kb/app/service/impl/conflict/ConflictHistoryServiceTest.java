package com.zhishiku.kb.app.service.impl.conflict;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.zhishiku.kb.app.auth.service.PermissionService;
import com.zhishiku.kb.app.domain.conflict.ConflictCheckEntity;
import com.zhishiku.kb.app.domain.conflict.ConflictPairEntity;
import com.zhishiku.kb.app.domain.conflict.ConflictSourceEntity;
import com.zhishiku.kb.app.domain.conflict.ConflictUsageEntity;
import com.zhishiku.kb.app.domain.dto.conflict.ConflictReadableSource;
import com.zhishiku.kb.app.domain.req.conflict.ConflictRequests;
import com.zhishiku.kb.app.enums.conflict.ConflictCheckState;
import com.zhishiku.kb.app.enums.conflict.ConflictErrorCode;
import com.zhishiku.kb.app.enums.conflict.ConflictFreshness;
import com.zhishiku.kb.app.enums.conflict.ConflictPairState;
import com.zhishiku.kb.app.mapper.conflict.KnowledgeConflictMapper;
import com.zhishiku.kb.common.domain.dto.conflict.ConflictProtocol;
import com.zhishiku.kb.common.enums.conflict.ConflictApplicabilityKind;
import com.zhishiku.kb.common.enums.conflict.ConflictSourceRole;
import com.zhishiku.kb.common.security.PermissionScope;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ConflictHistoryServiceTest {
    private final ConflictAccess access = mock(ConflictAccess.class);
    private final PermissionService permissions = mock(PermissionService.class);
    private final KnowledgeConflictMapper mapper = mock(KnowledgeConflictMapper.class);
    private final ConflictHistoryMaterial materials = mock(ConflictHistoryMaterial.class);
    private final ConflictHistoryService service = new ConflictHistoryService(access, permissions, mapper, materials, new ObjectMapper());
    private final ConflictCheckEntity check = new ConflictCheckEntity();
    private final ConflictSourceEntity main = source(1, ConflictSourceRole.MAIN);
    private final ConflictSourceEntity reference = source(2, ConflictSourceRole.REFERENCE);
    private final ConflictSourceEntity hidden = source(3, ConflictSourceRole.REFERENCE);
    private final ConflictPairEntity pair = pair(72, reference);
    private final ConflictPairEntity hiddenPair = pair(73, hidden);

    @BeforeEach
    void setup() {
        var identity = new ConflictAccess.CurrentIdentity(41, 8);
        when(access.requireOwner("token", 51)).thenReturn(identity);
        when(access.currentIdentity("token")).thenReturn(identity);
        var principal = mock(PermissionService.PrincipalHandle.class);
        var scope = mock(PermissionScope.class);
        when(scope.principalKeys()).thenReturn(new String[]{"1:41"});
        when(scope.clearanceLevel()).thenReturn((short) 3);
        when(permissions.principalOf(41)).thenReturn(principal);
        when(permissions.resolve(principal, PermissionService.PERM_VIEW)).thenReturn(scope);
        check.setId(51L);
        check.setOwnerUserId(41L);
        check.setStatus(ConflictCheckState.INCOMPLETE);
        check.setFinishedAt(OffsetDateTime.now());
        check.setContentExpiresAt(OffsetDateTime.now().plusDays(180));
        when(mapper.lockById(51, 41)).thenReturn(check);
        when(mapper.sources(51)).thenReturn(List.of(main, reference, hidden));
        when(mapper.pairs(51)).thenReturn(List.of(pair, hiddenPair));
        when(mapper.readableSource(1, 11, List.of("1:41"), (short) 3)).thenReturn(view(main, 11L, 1, false));
        when(mapper.readableSource(2, 12, List.of("1:41"), (short) 3)).thenReturn(view(reference, 12L, 1, false));
        when(materials.read(any())).thenReturn(mock(ConflictProtocol.Source.class));
        when(mapper.lockUsage(pair.getUsageId())).thenReturn(new ConflictUsageEntity());
    }

    @Test
    void hiddenReferenceContributesNoContentStatusUsageOrCountAndEditLossKeepsReadOnlyHistory() {
        var result = service.detail("token", 51);
        assertThat(result.pairs()).hasSize(1);
        assertThat(result.summary().visiblePairs().total()).isEqualTo(1);
        assertThat(result.summary().state()).isEqualTo(ConflictCheckState.COMPLETED);
        assertThat(result.pairs().getFirst().canReview()).isFalse();
        verify(materials, never()).read(hidden);
        verify(mapper, never()).findings(hiddenPair.getId());
        verify(mapper, never()).lockUsage(hiddenPair.getUsageId());
    }

    @Test
    void mainViewLossAndOtherOwnerAreHiddenBeforeAnyFindingsCanBeRead() {
        when(mapper.readableSource(1, 11, List.of("1:41"), (short) 3)).thenReturn(null);
        assertThatThrownBy(() -> service.detail("token", 51)).isInstanceOf(ConflictAccessFailure.class);
        when(access.requireOwner("other", 51)).thenThrow(new ConflictAccessFailure(ConflictErrorCode.FORBIDDEN_OR_NOT_FOUND, 404));
        assertThatThrownBy(() -> service.detail("other", 51)).isInstanceOf(ConflictAccessFailure.class);
        verify(mapper, never()).findings(anyLong());
    }

    @Test
    void publicationAndDateRevisionChangesKeepOriginalVersionAndDatesReadOnly() {
        when(mapper.readableSource(2, 12, List.of("1:41"), (short) 3)).thenReturn(view(reference, 99L, 2, true));
        var result = service.detail("token", 51).pairs().getFirst();
        assertThat(result.freshness()).isEqualTo(ConflictFreshness.NEEDS_RECHECK);
        assertThat(result.reference().versionId()).isEqualTo("12");
        assertThat(result.reference().applicabilityRevision()).isEqualTo("1");
        assertThat(result.reference().effectiveUntil()).isEqualTo(LocalDate.of(2026, 12, 31));
        assertThat(result.canReview()).isFalse();
    }

    @Test
    void sameVersionDateCorrectionAloneRequiresRecheck() {
        when(mapper.readableSource(2, 12, List.of("1:41"), (short) 3)).thenReturn(view(reference, 12L, 2, true));
        var result = service.detail("token", 51).pairs().getFirst();
        assertThat(result.freshness()).isEqualTo(ConflictFreshness.NEEDS_RECHECK);
        assertThat(result.canReview()).isFalse();
    }

    @Test
    void unverifiableSnapshotHidesFindingsAndReviewTextWhileDependencyFailureRemainsUnavailable() {
        when(materials.read(reference)).thenReturn(null);
        assertThat(service.detail("token", 51).pairs().getFirst().freshness()).isEqualTo(ConflictFreshness.UNVERIFIABLE);
        verify(mapper, never()).findings(anyLong());
        when(materials.read(reference)).thenThrow(new ConflictAccessFailure(ConflictErrorCode.DEPENDENCY_UNAVAILABLE, 503));
        assertThatThrownBy(() -> service.detail("token", 51)).isInstanceOfSatisfying(ConflictAccessFailure.class,
                error -> assertThat(error.errorCode()).isEqualTo(ConflictErrorCode.DEPENDENCY_UNAVAILABLE));
    }

    @Test
    void paginationUsesAuthorizedQueryAndSkipsRowsRevokedBetweenPageAndProjection() {
        var revoked = new ConflictCheckEntity();
        revoked.setId(52L);
        when(mapper.sources(52)).thenReturn(List.of(hidden));
        hidden.setRole(ConflictSourceRole.MAIN);
        when(mapper.visibleChecks(41, List.of("1:41"), (short) 3, null, 2)).thenReturn(List.of(revoked, check));
        when(mapper.visibleChecks(41, List.of("1:41"), (short) 3, 51L, 2)).thenReturn(List.of());
        var result = service.list("token", new ConflictRequests.PageQuery(null, 1));
        assertThat(result.items()).hasSize(1);
        assertThat(result.items().getFirst().checkId()).isEqualTo("51");
        assertThat(result.hasMore()).isFalse();
        verify(mapper).visibleChecks(41, List.of("1:41"), (short) 3, 51L, 2);
        verify(mapper, never()).listByOwner(anyLong(), any(), any(Integer.class));
    }

    private static ConflictSourceEntity source(long id, ConflictSourceRole role) {
        var source = new ConflictSourceEntity();
        source.setId(id);
        source.setRole(role);
        source.setDocumentId(id);
        source.setVersionId(id + 10);
        source.setApplicabilityRevision(1L);
        source.setApplicabilityKind(ConflictApplicabilityKind.DATE);
        source.setEffectiveUntil(LocalDate.of(2026, 12, 31));
        return source;
    }

    private static ConflictPairEntity pair(long id, ConflictSourceEntity reference) {
        var pair = new ConflictPairEntity();
        pair.setId(id);
        pair.setCheckId(51L);
        pair.setReferenceSourceId(reference.getId());
        pair.setStatus(ConflictPairState.COMPLETED);
        pair.setUsageId(UUID.randomUUID());
        return pair;
    }

    private static ConflictReadableSource view(ConflictSourceEntity source, Long current, long revision, boolean edit) {
        return new ConflictReadableSource(source.getDocumentId(), "可读资料", "当前空间", source.getVersionId(), 1, current, revision, edit);
    }
}
