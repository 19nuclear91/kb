package com.zhishiku.kb.app.service.impl.health;

import com.zhishiku.kb.app.auth.service.PermissionService;
import com.zhishiku.kb.app.document.mapper.PublishedDocumentMapper;
import com.zhishiku.kb.app.document.model.PublishedDocumentReference;
import com.zhishiku.kb.app.document.service.DocumentVersionAccessService;
import com.zhishiku.kb.app.domain.dto.health.HealthScanRows;
import com.zhishiku.kb.app.mapper.health.HealthScanMapper;
import com.zhishiku.kb.app.auth.service.PermissionService;
import com.zhishiku.kb.app.service.health.HealthFailure;
import com.zhishiku.kb.app.service.impl.health.HealthAccess;
import com.zhishiku.kb.common.conversation.SourceKey;
import com.zhishiku.kb.common.review.PublicationEvidence;
import com.zhishiku.kb.common.security.PermissionScope;
import org.junit.jupiter.api.Test;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyShort;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class HealthScanReadServiceTest {
    private static final long SPACE_ID = 9;
    private static final UUID SCAN_ID = UUID.fromString("73c03dd7-a6c6-4b85-953c-9ddb48a9b34b");
    private static final SourceKey LEFT = new SourceKey(11, 21);
    private static final SourceKey RIGHT = new SourceKey(12, 22);
    private static final SourceKey HIDDEN_LEFT = new SourceKey(13, 23);
    private static final SourceKey HIDDEN_RIGHT = new SourceKey(14, 24);
    private static final SourceKey STALE_LEFT = new SourceKey(15, 25);
    private static final SourceKey STALE_RIGHT = new SourceKey(16, 26);

    @Test
    void overviewShowsLatestAttemptAndPreviousSuccessfulPointerIndependently() {
        var fixture = fixture();
        when(fixture.mapper().latestAttemptBySpace(SPACE_ID)).thenReturn(task(UUID.randomUUID(), "FAILED", false));
        when(fixture.mapper().currentResultBySpace(SPACE_ID)).thenReturn(task(SCAN_ID, "SUCCEEDED", true));

        var overview = fixture.service().overview(SPACE_ID);

        assertThat(overview.latestAttempt().status()).isEqualTo("FAILED");
        assertThat(overview.latestSuccessfulScan().scanId()).isEqualTo(SCAN_ID.toString());
        assertThat(overview.latestSuccessfulScan().completedAt()).isNotNull();
    }

    @Test
    void candidateReadHidesEitherUnreadableSideAndCompactsVisibleOrdering() {
        var fixture = fixture();
        when(fixture.mapper().currentResultBySpace(SPACE_ID)).thenReturn(task(SCAN_ID, "SUCCEEDED", true));
        when(fixture.mapper().candidateRows(SCAN_ID, SPACE_ID, 5)).thenReturn(List.of(
                candidate(LEFT, RIGHT, 1, true, true),
                candidate(HIDDEN_LEFT, HIDDEN_RIGHT, 2, true, true),
                candidate(STALE_LEFT, STALE_RIGHT, 3, false, true)
        ));
        Set<SourceKey> visible = Set.of(LEFT, RIGHT, STALE_LEFT, STALE_RIGHT);
        when(fixture.versions().visible(any(PermissionService.PrincipalHandle.class), any(), any()))
                .thenReturn(visible);
        when(fixture.documents().visibleFixedSources(anyList(), anyList(), anyList(), anyShort())).thenReturn(List.of(
                reference(LEFT, "左标题"), reference(RIGHT, "右标题"), reference(STALE_LEFT, "旧版左标题"),
                reference(STALE_RIGHT, "右标题")));

        var result = fixture.service().currentCandidates(SPACE_ID);

        assertThat(result.available()).isTrue();
        assertThat(result.scanId()).isEqualTo(SCAN_ID.toString());
        assertThat(result.candidates()).hasSize(2);
        assertThat(result.candidates().get(0).leftTitle()).isEqualTo("左标题");
        assertThat(result.candidates().get(0).stale()).isFalse();
        assertThat(result.candidates().get(1).leftVersionId()).isEqualTo(Long.toString(STALE_LEFT.versionId()));
        assertThat(result.candidates().get(1).stale()).isTrue();
        verify(fixture.documents()).visibleFixedSources(anyList(), eq(List.of(SPACE_ID)), eq(List.of("1:7")),
                eq((short) 3));
    }

    @Test
    void noSuccessfulScanIsDistinctFromSuccessfulEmptyVisibleResult() {
        var fixture = fixture();
        when(fixture.mapper().currentResultBySpace(SPACE_ID)).thenReturn(null);

        var result = fixture.service().currentCandidates(SPACE_ID);

        assertThat(result.available()).isFalse();
        assertThat(result.scanId()).isNull();
        assertThat(result.candidates()).isEmpty();
        verify(fixture.mapper(), never()).candidateRows(any(), any(Long.class), any(Integer.class));
    }

    @Test
    void candidateWithOnlyOneReadableFixedVersionIsHiddenWithoutShowingTheReadableHalf() {
        var fixture = fixture();
        when(fixture.mapper().currentResultBySpace(SPACE_ID)).thenReturn(task(SCAN_ID, "SUCCEEDED", true));
        when(fixture.mapper().candidateRows(SCAN_ID, SPACE_ID, 5)).thenReturn(List.of(
                candidate(LEFT, RIGHT, 1, true, false)));
        when(fixture.versions().visible(any(PermissionService.PrincipalHandle.class), any(), any()))
                .thenReturn(Set.of(LEFT));
        when(fixture.documents().visibleFixedSources(anyList(), anyList(), anyList(), anyShort()))
                .thenReturn(List.of(reference(LEFT, "可读标题")));

        var result = fixture.service().currentCandidates(SPACE_ID);

        assertThat(result.available()).isTrue();
        assertThat(result.candidates()).isEmpty();
        verify(fixture.documents()).visibleFixedSources(eq(List.of(LEFT)), eq(List.of(SPACE_ID)),
                eq(List.of("1:7")), eq((short) 3));
    }

    @Test
    void incompleteOrOutOfOrderCandidateRowsFailWithoutReturningPartialPairs() {
        var fixture = fixture();
        when(fixture.mapper().currentResultBySpace(SPACE_ID)).thenReturn(task(SCAN_ID, "SUCCEEDED", true));
        when(fixture.mapper().candidateRows(SCAN_ID, SPACE_ID, 5)).thenReturn(List.of(
                candidate(LEFT, RIGHT, 2, true, true)));

        assertThatThrownBy(() -> fixture.service().currentCandidates(SPACE_ID))
                .isInstanceOf(HealthFailure.class);
        verify(fixture.versions(), never()).visible(any(), any(), any());
    }

    private static Fixture fixture() {
        var access = mock(HealthAccess.class);
        var actor = mock(PermissionService.PrincipalHandle.class);
        var view = PermissionScope.of(7, (short) 3, List.of(SPACE_ID), List.of("1:7"));
        when(access.requireContext(SPACE_ID)).thenReturn(new HealthAccess.Context(7, view));
        var mapper = mock(HealthScanMapper.class);
        var permissions = mock(PermissionService.class);
        when(permissions.principalOf(7)).thenReturn(actor);
        var versions = mock(DocumentVersionAccessService.class);
        var documents = mock(PublishedDocumentMapper.class);
        var service = new HealthScanReadServiceImpl(access, mapper, permissions, versions, documents);
        return new Fixture(service, mapper, versions, documents);
    }

    private static HealthScanRows.Task task(UUID scanId, String state, boolean current) {
        var now = OffsetDateTime.parse("2026-12-12T12:00:00+08:00");
        return new HealthScanRows.Task(scanId, UUID.randomUUID(), 7, 3, SPACE_ID, "remote-v1", 7,
                "a".repeat(64), 0.82, 100, 1000, 20, 4, state, current,
                1, null, null, 1, now.plusMinutes(5), now, now, "SUCCEEDED".equals(state) ? now.plusSeconds(3) : now);
    }

    private static HealthScanRows.CandidateRead candidate(SourceKey left, SourceKey right, int order,
                                                            boolean leftCurrent, boolean rightCurrent) {
        return new HealthScanRows.CandidateRead(left.documentId(), left.versionId(), right.documentId(),
                right.versionId(), order, leftCurrent, rightCurrent);
    }

    private static PublishedDocumentReference reference(SourceKey key, String title) {
        return new PublishedDocumentReference(key.documentId(), key.versionId(), title, PublicationEvidence.PUBLISHED);
    }

    private record Fixture(HealthScanReadServiceImpl service, HealthScanMapper mapper,
                           DocumentVersionAccessService versions, PublishedDocumentMapper documents) {
    }
}
