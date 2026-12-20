package com.zhishiku.kb.app.service.impl.answercard;

import com.zhishiku.kb.app.auth.model.Permission;
import com.zhishiku.kb.app.auth.service.PermissionService;
import com.zhishiku.kb.app.domain.answercard.AnswerCardSource;
import com.zhishiku.kb.app.domain.dto.answercard.AnswerCardImpactPageInput;
import com.zhishiku.kb.app.domain.dto.answercard.AnswerCardImpactRows;
import com.zhishiku.kb.app.domain.dto.answercard.AnswerCardSourceKey;
import com.zhishiku.kb.app.mapper.answercard.AnswerCardImpactQueryMapper;
import com.zhishiku.kb.app.mapper.answercard.AnswerCardMapper;
import com.zhishiku.kb.app.service.answercard.AnswerCardFailure;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class AnswerCardImpactReadServiceTest {
    private static final long ACTOR = 9007199254740993L;
    private static final OffsetDateTime NOW = OffsetDateTime.parse("2026-12-19T12:00:00+08:00");
    private final AnswerCardImpactQueryMapper impacts = mock(AnswerCardImpactQueryMapper.class);
    private final AnswerCardMapper cards = mock(AnswerCardMapper.class);
    private final AnswerCardAccess access = mock(AnswerCardAccess.class);
    private final PermissionService.PrincipalHandle handle = mock(PermissionService.PrincipalHandle.class);
    private final AnswerCardImpactReadServiceImpl service = new AnswerCardImpactReadServiceImpl(impacts, cards, access);

    @BeforeEach
    void principal() {
        when(handle.userId()).thenReturn(ACTOR);
    }

    @Test
    void mineUsesTheAuthenticatedPrincipalAndReturnsExactIdsWithFixedSources() {
        when(access.current(ACTOR)).thenReturn(handle);
        when(handle.functionalPermissions()).thenReturn(Set.of(Permission.ANSWER_CARD_WRITE.code()));
        when(cards.now()).thenReturn(NOW);
        when(impacts.mine(ACTOR, null, null, null, 21)).thenReturn(List.of(task()));
        when(impacts.sources(ACTOR, 9007199254741001L)).thenReturn(List.of(source()));

        var page = service.mine(ACTOR, new AnswerCardImpactPageInput(null, null, 20, null));

        assertThat(page.items()).hasSize(1);
        assertThat(page.items().getFirst().taskId()).isEqualTo("9007199254741001");
        assertThat(page.items().getFirst().cardId()).isEqualTo("9007199254741003");
        assertThat(page.items().getFirst().sources().getFirst().originalVersionId()).isEqualTo("9007199254741005");
        assertThat(page.asOfDate()).isEqualTo(LocalDate.of(2026, 12, 19));
        assertThat(page.items().getFirst().status()).isEqualTo("PENDING");
    }

    @Test
    void documentQueryReturnsOnlyServerCountsAndRequiresTheFixedPublishedVersion() {
        when(access.current(ACTOR)).thenReturn(handle);
        when(handle.functionalPermissions()).thenReturn(Set.of(Permission.ANSWER_CARD_REVIEW.code()));
        when(cards.now()).thenReturn(NOW);
        when(impacts.documentCoverage(31L, 33L)).thenReturn("COMPLETE");
        when(impacts.documentCounts(ACTOR, 31L, 33L)).thenReturn(List.of(
                new AnswerCardImpactRows.Count("PENDING", 2),
                new AnswerCardImpactRows.Count("COMPLETED", 1)));
        when(impacts.documents(ACTOR, 31L, 33L, "PENDING", null, 21)).thenReturn(List.of(task("PUBLICATION")));
        when(impacts.sources(ACTOR, 9007199254741001L)).thenReturn(List.of(source()));

        var page = service.documents(ACTOR, 31L, 33L,
                new AnswerCardImpactPageInput(null, "PENDING", 20, null));

        assertThat(page.coverage()).isEqualTo("COMPLETE");
        assertThat(page.statusCounts().pending()).isEqualTo("2");
        assertThat(page.statusCounts().completed()).isEqualTo("1");
        assertThat(page.items().getFirst().matchedChangeTypes()).containsExactly("PUBLICATION");
        assertThat(page.items()).hasSize(1);
        verify(access).requireSources(eq(handle), eq(List.of(new AnswerCardSourceKey(31L, 33L, 0))), eq(false));
    }

    @Test
    void inconsistentCoverageFailsClosedInsteadOfReturningAnEmptyResult() {
        when(access.current(ACTOR)).thenReturn(handle);
        when(handle.functionalPermissions()).thenReturn(Set.of(Permission.ANSWER_CARD_WRITE.code()));
        when(impacts.documentCoverage(31L, 33L)).thenReturn(null);

        assertThatThrownBy(() -> service.documents(ACTOR, 31L, 33L,
                new AnswerCardImpactPageInput(null, null, 20, null)))
                .isInstanceOf(AnswerCardFailure.class)
                .extracting(failure -> ((AnswerCardFailure) failure).status()).isEqualTo(503);
    }

    @Test
    void pendingCoverageWithNoVisibleRowsReturnsZeroVisibleCountsWithoutClaimingCompletion() {
        when(access.current(ACTOR)).thenReturn(handle);
        when(handle.functionalPermissions()).thenReturn(Set.of(Permission.ANSWER_CARD_WRITE.code()));
        when(cards.now()).thenReturn(NOW);
        when(impacts.documentCoverage(31L, 33L)).thenReturn("PENDING");
        when(impacts.documentCounts(ACTOR, 31L, 33L)).thenReturn(List.of());
        when(impacts.documents(ACTOR, 31L, 33L, null, null, 21)).thenReturn(List.of());

        var page = service.documents(ACTOR, 31L, 33L,
                new AnswerCardImpactPageInput(null, null, 20, null));

        assertThat(page.coverage()).isEqualTo("PENDING");
        assertThat(page.items()).isEmpty();
        assertThat(page.statusCounts().pending()).isEqualTo("0");
        assertThat(page.statusCounts().completed()).isEqualTo("0");
    }

    @Test
    void missingOrUnknownDocumentCountsFailClosedBeforeReadingThePage() {
        when(access.current(ACTOR)).thenReturn(handle);
        when(handle.functionalPermissions()).thenReturn(Set.of(Permission.ANSWER_CARD_REVIEW.code()));
        when(cards.now()).thenReturn(NOW);
        when(impacts.documentCoverage(31L, 33L)).thenReturn("COMPLETE");
        when(impacts.documentCounts(ACTOR, 31L, 33L)).thenReturn(null);

        assertThatThrownBy(() -> service.documents(ACTOR, 31L, 33L,
                new AnswerCardImpactPageInput(null, null, 20, null)))
                .isInstanceOf(AnswerCardFailure.class)
                .extracting(failure -> ((AnswerCardFailure) failure).status()).isEqualTo(503);

        when(impacts.documentCounts(ACTOR, 31L, 33L)).thenReturn(List.of(new AnswerCardImpactRows.Count("HIDDEN", 4)));
        assertThatThrownBy(() -> service.documents(ACTOR, 31L, 33L,
                new AnswerCardImpactPageInput(null, null, 20, null)))
                .isInstanceOf(AnswerCardFailure.class)
                .extracting(failure -> ((AnswerCardFailure) failure).status()).isEqualTo(503);
        org.mockito.Mockito.verify(impacts, org.mockito.Mockito.never())
                .documents(ACTOR, 31L, 33L, null, null, 21);
    }

    @Test
    void mapperRowsMustMatchTheRequestedImpactStatus() {
        when(access.current(ACTOR)).thenReturn(handle);
        when(handle.functionalPermissions()).thenReturn(Set.of(Permission.ANSWER_CARD_WRITE.code()));
        when(cards.now()).thenReturn(NOW);
        when(impacts.mine(ACTOR, null, "COMPLETED", null, 21)).thenReturn(List.of(task()));

        assertThatThrownBy(() -> service.mine(ACTOR,
                new AnswerCardImpactPageInput(null, "COMPLETED", 20, null)))
                .isInstanceOf(AnswerCardFailure.class)
                .extracting(failure -> ((AnswerCardFailure) failure).status()).isEqualTo(503);
    }

    @Test
    void noSourceBlockerCanBeExposedAsItsFixedCategoryWithoutTreatingItAsCompletion() {
        when(access.current(ACTOR)).thenReturn(handle);
        when(handle.functionalPermissions()).thenReturn(Set.of(Permission.ANSWER_CARD_WRITE.code()));
        var blocked = new AnswerCardImpactRows.Task(71, 73, 9, "受阻问题", "BLOCKED", 75, 2,
                NOW.minusDays(2), NOW.minusDays(1), false, NOW.minusDays(2), "NO_SOURCE", null, null, null, false,
                ACTOR, "当前责任人", null, "");
        when(impacts.task(ACTOR, 71L)).thenReturn(blocked);
        when(impacts.sources(ACTOR, 71L)).thenReturn(List.of(source(71)));

        var task = service.task(ACTOR, 71);

        assertThat(task.status()).isEqualTo("BLOCKED");
        assertThat(task.blocker()).isEqualTo("NO_SOURCE");
        assertThat(task.responsible().userId()).isEqualTo(Long.toString(ACTOR));
        assertThat(task.sources().getFirst().originalDates().untilKind()).isEqualTo("UNDECLARED");
        assertThat(task.sources().getFirst().targetDates().effectiveUntil()).isEqualTo(LocalDate.of(2027, 12, 31));
        assertThat(task.completedAt()).isNull();
        assertThat(task.completedRevisionId()).isNull();
    }

    @Test
    void completedMineFilterUsesTheRequestedSpaceAndKeepsTheClosureEvidenceProjection() {
        when(access.current(ACTOR)).thenReturn(handle);
        when(handle.functionalPermissions()).thenReturn(Set.of(Permission.ANSWER_CARD_WRITE.code()));
        when(cards.now()).thenReturn(NOW);
        when(impacts.mine(ACTOR, 9L, "COMPLETED", null, 21)).thenReturn(List.of(
                new AnswerCardImpactRows.Task(71, 73, 9, "已完成的问题", "COMPLETED", 75, 2,
                        NOW.minusDays(2), NOW.minusDays(1), false, NOW.minusDays(2), null, 77L, 4L,
                        NOW.minusDays(1), false, null, null, null, "")));
        when(impacts.sources(ACTOR, 71L)).thenReturn(List.of(source(71)));
        when(cards.sources(77L)).thenReturn(List.of(new AnswerCardSource(77, 32, 35, 0, null, "UNDECLARED", null)));

        var page = service.mine(ACTOR, new AnswerCardImpactPageInput(9L, "COMPLETED", 20, null));

        assertThat(page.items()).hasSize(1);
        assertThat(page.items().getFirst().status()).isEqualTo("COMPLETED");
        assertThat(page.items().getFirst().taskId()).isEqualTo("71");
        verify(impacts).mine(ACTOR, 9L, "COMPLETED", null, 21);
    }

    @Test
    void initializationProgressRequiresOnlyTheExplicitGlobalReportsPermission() {
        when(access.current(ACTOR)).thenReturn(handle);
        when(handle.functionalPermissions()).thenReturn(Set.of(Permission.OPERATIONS_REPORTS_READ.code()));
        when(impacts.initialization()).thenReturn(new AnswerCardImpactRows.Initialization("SCANNING", 31, 99,
                50, 12, 1, 0, 1, 0, NOW));

        var progress = service.initialization(ACTOR);

        assertThat(progress.phase()).isEqualTo("SCANNING");
        assertThat(progress.checkedCount()).isEqualTo("12");
        assertThat(progress.failureCounts().cardCheckFailed()).isEqualTo("1");
        verify(access).requireFunction(handle, Permission.OPERATIONS_REPORTS_READ);
        verify(impacts).initialization();
    }

    @Test
    void initializationProgressRejectsSpaceManagementWithoutGlobalReportsPermission() {
        when(access.current(ACTOR)).thenReturn(handle);
        when(handle.functionalPermissions()).thenReturn(Set.of(Permission.SPACE_MANAGE_ALL.code()));
        doThrow(AnswerCardFailure.forbidden()).when(access)
                .requireFunction(handle, Permission.OPERATIONS_REPORTS_READ);

        assertThatThrownBy(() -> service.initialization(ACTOR))
                .isInstanceOf(AnswerCardFailure.class)
                .extracting(failure -> ((AnswerCardFailure) failure).status()).isEqualTo(403);
        verifyNoInteractions(impacts);
    }

    @Test
    void missingInitializationProgressFailsClosedInsteadOfReturningZeroCounts() {
        when(access.current(ACTOR)).thenReturn(handle);
        when(handle.functionalPermissions()).thenReturn(Set.of(Permission.OPERATIONS_REPORTS_READ.code()));
        when(impacts.initialization()).thenReturn(null);

        assertThatThrownBy(() -> service.initialization(ACTOR))
                .isInstanceOf(AnswerCardFailure.class)
                .extracting(failure -> ((AnswerCardFailure) failure).status()).isEqualTo(503);
    }

    @Test
    void initializationIncludesOnlyFixedFailureCountsAndRejectsInconsistentTotals() {
        when(access.current(ACTOR)).thenReturn(handle);
        when(impacts.initialization()).thenReturn(new AnswerCardImpactRows.Initialization(
                "SCANNING", 31, 99, 50, 12, 4, 1, 3, 0, NOW));

        var progress = service.initialization(ACTOR);

        assertThat(progress.unresolvedFailures()).isEqualTo("4");
        assertThat(progress.failureCounts().discoveryFailed()).isEqualTo("1");
        assertThat(progress.failureCounts().cardCheckFailed()).isEqualTo("3");
        assertThat(progress.failureCounts().summaryFailed()).isEqualTo("0");

        for (var invalid : List.of(
                new AnswerCardImpactRows.Initialization("SCANNING", 31, 99, 50, 12, 0, 1, 3, 0, NOW),
                new AnswerCardImpactRows.Initialization("SCANNING", 31, 99, 50, 12, 2, 2, 0, 0, NOW),
                new AnswerCardImpactRows.Initialization("SUMMARIZING", 31, 99, 50, 12, 0, 0, -1, 1, NOW),
                new AnswerCardImpactRows.Initialization("DONE", 31, 99, 50, 12, 1, 0, 0, 1, NOW))) {
            when(impacts.initialization()).thenReturn(invalid);
            assertThatThrownBy(() -> service.initialization(ACTOR))
                    .isInstanceOf(AnswerCardFailure.class)
                    .extracting(failure -> ((AnswerCardFailure) failure).status()).isEqualTo(503);
        }
    }

    private static AnswerCardImpactRows.Task task() {
        return task("");
    }

    private static AnswerCardImpactRows.Task task(String matched) {
        return new AnswerCardImpactRows.Task(9007199254741001L, 9007199254741003L, 7L, "标准问题", "PENDING",
                9007199254741004L, 2, NOW.minusDays(1), NOW, false, NOW, null, null, null, null, false,
                null, null, null, matched);
    }

    private static AnswerCardImpactRows.Source source() {
        return source(9007199254741001L);
    }

    private static AnswerCardImpactRows.Source source(long taskId) {
        return new AnswerCardImpactRows.Source(taskId, 31L, "公开制度", 9007199254741005L, 3,
                9007199254741006L, 4, 1, 2, 2, NOW.minusDays(1), NOW, false, "PUBLICATION,APPLICABILITY",
                null, "UNDECLARED", null, null, "DATE", LocalDate.of(2027, 12, 31));
    }
}
