package com.zhishiku.kb.app.service.impl.answercard;

import com.zhishiku.kb.app.domain.dto.answercard.AnswerCardDates;
import com.zhishiku.kb.app.service.impl.answercard.ImpactMemory.Action;
import com.zhishiku.kb.app.service.impl.answercard.ImpactMemory.Approval;
import com.zhishiku.kb.app.service.impl.answercard.ImpactMemory.Draft;
import com.zhishiku.kb.app.service.impl.answercard.ImpactMemory.Source;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static com.zhishiku.kb.app.service.impl.answercard.ImpactMemory.CUT;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

class AnswerCardImpactLifecycleTest {
    private static final Source V1 = new Source(1, 11, 0);
    private static final Source V2 = new Source(1, 12, 0);
    private static final Source V3 = new Source(1, 13, 0);
    private static final Source OTHER = new Source(2, 21, 3);
    private final ImpactMemory store = new ImpactMemory();

    @Test
    void equalTimestampsAndOrderGapsUseExclusiveLowerInclusiveUpperAndNewBindings() {
        store.publish(1, 101, 20, V1);
        store.event(17, new Source(1, 9, 0), "PUBLICATION");
        store.event(20, V1, "PUBLICATION");
        store.event(21, V2, "PUBLICATION");
        store.event(30, V3, "PUBLICATION");
        store.analyze(17);
        store.analyze(20);
        assertThat(store.tasks).isEmpty();
        store.analyze(21);
        store.current.put(2L, OTHER);
        store.approve(101, 102, 1, 30, OTHER);
        store.analyze(30);
        store.event(31, new Source(1, 14, 0), "PUBLICATION");
        store.analyze(31);
        assertThat(store.tasks).containsOnlyKeys(101L);
        var old = store.tasks.get(101L);
        assertThat(old.changes).containsOnlyKeys(21L, 30L);
        assertThat(old.closure).containsExactlyEntriesOf(Map.of(1L, V3));
        assertThat(old.signal).isEqualTo(21);
        store.event(45, new Source(2, 21, 4), "APPLICABILITY");
        store.analyze(45);
        assertThat(store.tasks.get(102L).changes).containsOnlyKeys(45L);
        assertThat(store.events.values()).extracting(e -> e.occurredAt()).containsOnly(ImpactMemory.TIME);
    }

    @Test
    void closureNeedsIndependentMatchingEvidenceAllTargetsAndCannotBeOverwritten() {
        store.publish(1, 101, CUT, V1, OTHER);
        store.event(21, V2, "PUBLICATION");
        store.analyze(21);
        var task = store.tasks.get(101L);
        var valid = new Approval(1, 101, 102, 5, 7, 23, true);
        var targets = Map.of(1L, V2, 2L, OTHER);
        assertThatThrownBy(() -> task.complete(valid, targets)).isInstanceOf(IllegalStateException.class);
        store.approvals.put(5L, valid);
        for (var invalid : List.of(new Approval(2, 101, 102, 5, 7, 23, true),
                new Approval(1, 101, 102, 6, 7, 23, true), new Approval(1, 101, 102, 5, 7, 23, false),
                new Approval(1, 101, 102, 5, 8, 23, true), new Approval(1, 101, 103, 5, 7, 23, true))) {
            assertThatThrownBy(() -> task.complete(invalid, targets)).isInstanceOf(IllegalStateException.class);
        }
        assertThatThrownBy(() -> task.complete(valid, Map.of(1L, V2))).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> task.complete(valid, Map.of(1L, V1, 2L, OTHER))).isInstanceOf(IllegalStateException.class);
        assertThat(task.status()).isEqualTo("PENDING");
        task.complete(valid, targets);
        assertThatThrownBy(() -> task.complete(valid, targets)).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> task.closure.put(1L, V3)).isInstanceOf(UnsupportedOperationException.class);
        assertThat(task.status()).isEqualTo("COMPLETED");
    }

    @Test
    void reverseLookupResumesAcrossPagesAndDeduplicatesConcurrentAndOutOfOrderChanges() {
        for (long card : List.of(5L, 2L, 8L)) {
            store.publish(card, 100 - card, CUT, V1, OTHER, new Source(3, 31, 0));
        }
        store.publish(9, 109, CUT, V1);
        store.approve(109, 110, 9, 15, OTHER);
        store.save(110, 16, V1);
        store.event(21, V2, "PUBLICATION");
        store.event(25, V3, "PUBLICATION");
        store.event(28, new Source(2, 21, 4), "APPLICABILITY");
        store.event(29, new Source(2, 21, 5), "APPLICABILITY");
        store.event(30, new Source(2, 22, 1), "APPLICABILITY");
        assertThat(store.page(25)).isFalse();
        assertThat(store.locks).containsExactly(5L, 8L);
        assertThat(store.cursors.get(25L)).isEqualTo(95);
        store.analyze(21);
        assertThat(store.page(25)).isTrue();
        assertThat(store.cursors.get(25L)).isEqualTo(98);
        assertThat(store.locks.getLast()).isEqualTo(2);
        assertThat(store.tasks).hasSize(3);
        store.cursors.remove(25L);
        store.analyze(25);
        store.analyze(29);
        store.analyze(28);
        store.analyze(30);
        assertThat(store.tasks).hasSize(4);
        assertThat(store.tasks.get(110L).changes).containsOnlyKeys(28L, 29L);
        for (long card : List.of(2L, 5L, 8L)) {
            var task = store.tasks.get(100 - card);
            assertThat(task.changes.keySet()).containsExactly(21L, 25L, 28L, 29L);
            assertThat(task.history).containsExactly("CREATED", "MERGED", "MERGED", "MERGED", "MERGED");
            assertThat(task.signal).isEqualTo(29);
            assertThat(task.base.sources()).contains(OTHER);
        }
        assertThat(store.page(30)).isTrue();
        assertThat(store.cursors.get(30L)).isZero();
    }

    @Test
    void approvalBetweenCandidateAndCardLockSkipsUntrackedHistoryAndDoesNotNotify() {
        store.publish(1, 101, CUT, V1);
        store.event(21, V2, "PUBLICATION");
        store.beforeLock = () -> store.approve(101, 102, 9, 21, V2);
        store.analyze(21);
        assertThat(store.tasks).isEmpty();
        verify(store.work, never()).queueReview(1, 101);
        store.event(31, V3, "PUBLICATION");
        store.analyze(31);
        assertThat(store.tasks).containsOnlyKeys(102L);
    }

    @Test
    void frozenOldRoundAndViewingDoNotStartProgressButEarlierLateEventRestoresSavedWork() {
        store.publish(1, 101, CUT, V1, OTHER);
        store.save(101, 11, V1, OTHER);
        store.actions.add(new Action(101, 12, "IN_REVIEW", 1));
        store.event(21, V2, "PUBLICATION");
        store.analyze(21);
        var task = store.tasks.get(101L);
        assertThat(task.reviewSourceChanged()).isTrue();
        assertThat(task.status()).isEqualTo("PENDING");
        assertThat(task.relevantActions()).isEmpty();
        store.actions.add(new Action(101, 21, "WITHDRAWN", 1));
        assertThat(task.status()).isEqualTo("PENDING");
        store.save(101, 22, V2, OTHER);
        assertThat(task.status()).isEqualTo("EDITING");
        store.actions.add(new Action(101, 22, "IN_REVIEW", 2));
        assertThat(task.status()).isEqualTo("IN_REVIEW");
        store.event(25, new Source(2, 21, 4), "APPLICABILITY");
        assertThat(task.reviewSourceChanged()).isTrue();
        assertThatThrownBy(() -> store.approve(101, 102, 2, 25, V2, OTHER)).isInstanceOf(IllegalStateException.class);
        store.actions.add(new Action(101, 25, "REJECTED", 2));
        assertThat(task.status()).isEqualTo("EDITING");
        store.save(101, 25, V2, store.current.get(2L));
        store.actions.add(new Action(101, 25, "IN_REVIEW", 3));
        assertThat(task.reviewSourceChanged()).isFalse();
        store.actions.add(new Action(101, 25, "WITHDRAWN", 3));
        assertThat(task.status()).isEqualTo("EDITING");
        store.actions.add(new Action(101, 25, "IN_REVIEW", 4));
        assertThat(task.status()).isEqualTo("IN_REVIEW");
        store.analyze(25);
        assertThat(task.changes).hasSize(2);
    }

    @Test
    void delayedEventIdentifiesDraftSavedBeforeTaskAndBackfillsOnlyRelatedActions() {
        store.publish(1, 101, CUT, V1);
        store.event(21, V2, "PUBLICATION");
        store.save(101, 21, V2);
        store.event(25, V3, "PUBLICATION");
        store.analyze(25);
        var task = store.tasks.get(101L);
        assertThat(task.status()).isEqualTo("PENDING");
        store.analyze(21);
        assertThat(task.status()).isEqualTo("EDITING");
        assertThat(task.relevantActions()).containsExactly(new Action(101, 21, "DRAFT", 0));
        assertThat(task.signal).isEqualTo(25);
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void initializationAndRealtimeShareBaselineEvenAfterTwoMoreCorrectionsAndTransfer(boolean scanFirst) {
        store.publish(1, 101, CUT, V1, OTHER);
        var v5 = new Source(1, 15, 2);
        var v6 = new Source(1, 16, 0);
        store.current.put(1L, v5);
        store.applicability.put(15L, 2L);
        store.event(11, new Source(1, 15, 3), "APPLICABILITY");
        store.event(12, new Source(1, 15, 4), "APPLICABILITY");
        store.event(14, v6, "PUBLICATION");
        store.assign(1, 8, 14);
        store.now = store.now.plusDays(3);
        var created = store.now;
        if (scanFirst) {
            store.scan(1);
        }
        store.analyze(14);
        store.now = store.now.plusDays(1);
        store.scan(1);
        store.analyze(11);
        store.analyze(12);
        var task = store.tasks.get(101L);
        assertThat(task.initial).containsExactlyEntriesOf(Map.of(1L, v5));
        assertThat(task.changes).containsExactlyEntriesOf(Map.of(14L, v6));
        assertThat(task.history).containsExactly("CREATED", "MERGED", "MERGED");
        assertThat(task.owner()).isEqualTo(8);
        assertThat(task.created).isEqualTo(created);
    }

    @Test
    void firstDeclarationStartsAtZeroAndEmptyPointerUnpublishedReapprovedOrOverdueAloneDoNotBackfill() {
        store.publish(1, 101, CUT, V1);
        store.publish(2, 102, CUT, OTHER);
        store.publish(3, 103, CUT, new Source(3, 31, 0));
        store.publish(4, 104, CUT, V1);
        store.current.remove(2L);
        store.event(11, new Source(1, 11, 1), "APPLICABILITY");
        store.event(13, new Source(1, 11, 2), "APPLICABILITY");
        store.event(15, new Source(2, 22, 0), "PUBLICATION");
        store.approve(104, 105, 2, 15, store.current.get(1L));
        store.now = store.now.plusYears(3);
        for (long card = 1; card <= 5; card++) {
            store.scan(card);
        }
        assertThat(store.tasks).isEmpty();
        store.analyze(13);
        store.analyze(11);
        assertThat(store.tasks).containsOnlyKeys(101L);
        assertThat(store.tasks.get(101L).initial).isEmpty();
        assertThat(store.tasks.get(101L).changes).containsOnlyKeys(11L, 13L);
    }

    @Test
    void qualificationRecoversAcrossMidnightAndNeverInfersNoSourceFromMissingFactsOrAnEmptyDraft() {
        store.publish(1, 101, CUT, V1);
        store.event(21, V2, "PUBLICATION");
        store.analyze(21);
        var task = store.tasks.get(101L);
        store.save(101, 21);
        store.refresh(task);
        assertThat(task.blocker).isNull();
        store.drafts.put(101L, new Draft(21, List.of(V2), false, ImpactMemory.OPEN));
        store.current.remove(1L);
        store.refresh(task);
        assertThat(task.blocker).isNull();
        store.save(101, 21, V2);
        store.refresh(task);
        assertThat(task.blocker).isEqualTo("NO_SOURCE");
        store.current.put(1L, V2);
        store.dates.put(12L, new AnswerCardDates(null, "DATE", LocalDate.of(2026, 12, 19)));
        store.refresh(task);
        assertThat(task.status()).isEqualTo("EDITING");
        store.now = store.now.plusMinutes(1);
        store.refresh(task);
        store.refresh(task);
        assertThat(task.blocker).isEqualTo("NO_SOURCE");
        store.current.put(2L, OTHER);
        store.save(101, 22, V2, OTHER);
        store.refresh(task);
        assertThat(task.status()).isEqualTo("EDITING");
        store.disqualified.add(99L);
        store.refresh(task);
        assertThat(task.status()).isEqualTo("EDITING");
        store.disqualified.add(7L);
        store.failQualification = true;
        assertThatThrownBy(() -> store.refresh(task)).isInstanceOf(IllegalStateException.class);
        assertThat(task.blocker).isNull();
        store.failQualification = false;
        store.refresh(task);
        assertThat(task.blocker).isEqualTo("NEEDS_REASSIGN");
        store.archived.add(1L);
        store.refresh(task);
        assertThat(task.blocker).isEqualTo("ARCHIVED");
        store.archived.clear();
        store.disqualified.clear();
        store.refresh(task);
        assertThat(task.status()).isEqualTo("EDITING");
        assertThat(task.history).containsExactly("CREATED", "MERGED", "BLOCKED:NO_SOURCE", "RECOVERED",
                "BLOCKED:NO_SOURCE", "RECOVERED", "BLOCKED:NEEDS_REASSIGN", "BLOCKED:ARCHIVED", "RECOVERED");
    }
}
