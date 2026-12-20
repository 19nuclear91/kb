package com.zhishiku.kb.app.service.impl.answercard;

import com.zhishiku.kb.app.domain.dto.answercard.AnswerCardImpactWork.DeliveryClaim;
import com.zhishiku.kb.app.notification.model.ImpactNotificationFact;
import com.zhishiku.kb.app.notification.model.NotificationRow;
import com.zhishiku.kb.app.notification.model.NotificationTarget;
import com.zhishiku.kb.app.notification.service.NotificationTargetRegistry;
import com.zhishiku.kb.app.service.impl.answercard.ImpactMemory.Action;
import com.zhishiku.kb.app.service.impl.answercard.ImpactMemory.Source;
import com.zhishiku.kb.app.service.impl.answercard.ImpactMemory.Task;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** 同一组模拟事件贯穿分析短事务、资格复查、提醒领取、派生和收件箱目标解析。 */
class AnswerCardImpactDeliveryTest {
    private static final Source V1 = new Source(1, 11, 0);
    private static final Source V2 = new Source(1, 12, 0);
    private static final Source V3 = new Source(1, 13, 0);
    private static final Source V4 = new Source(1, 14, 0);
    private final ImpactMemory db = new ImpactMemory();
    private final AnswerCardImpactDeliveryTransaction delivery = new AnswerCardImpactDeliveryTransaction(db.work, db.properties);
    private final AnswerCardImpactNotificationService service = new AnswerCardImpactNotificationService(delivery, db.properties);
    private final NotificationTargetRegistry registry = new NotificationTargetRegistry(List.of(new AnswerCardImpactNotificationTargets()));
    private final Map<UUID, Job> jobs = new LinkedHashMap<>();
    private final Set<Long> cardManagers = new HashSet<>();
    private final Set<Long> globalManagers = new HashSet<>();
    private final Set<Long> sourceManagers = new HashSet<>();
    private final List<UUID> locked = new ArrayList<>();
    private boolean failManagers;
    private boolean loseReceipt;
    private boolean summaryComplete;
    private long summaryCursor;

    private final class Job {
        final UUID id = UUID.randomUUID();
        final String kind;
        final Task task;
        final long recipient;
        final long epoch;
        final Map<Task, Long> members = new HashMap<>();
        long signal;
        long token;
        String owner;
        UUID notification;
        Instant read;
        long readCut;
        boolean suppressed;

        Job(String kind, Task task, long recipient, long epoch, long signal) {
            this.kind = kind;
            this.task = task;
            this.recipient = recipient;
            this.epoch = epoch;
            this.signal = signal;
            jobs.put(id, this);
        }

        boolean eligible() {
            return switch (kind) {
                case "REVIEW" -> member(task, epoch) && task.signal == signal;
                case "SUMMARY" -> members.entrySet().stream().anyMatch(e -> member(e.getKey(), e.getValue()));
                case "REASSIGN" -> task.completion == null && task.epoch == epoch && "NEEDS_REASSIGN".equals(task.reason())
                        && (cardManagers.contains(recipient) || globalManagers.contains(recipient));
                default -> throw new IllegalStateException();
            };
        }

        boolean member(Task candidate, long tenure) {
            String reason = candidate.reason();
            return candidate.completion == null && candidate.owner() == recipient && candidate.tenure() == tenure
                    && (reason == null || "NO_SOURCE".equals(reason));
        }

        NotificationRow row() {
            var fact = new ImpactNotificationFact(id, kind, task == null ? null : task.id, task == null ? null : 9L,
                    recipient, epoch, signal, notification != null, eligible());
            return new NotificationRow(1, notification, recipient, "ANSWER_CARD_IMPACT_" + kind, Instant.EPOCH, read,
                    null, null, null, null, false, false, false, false, null, null, false, null, null, null,
                    null, false, false, null, null, fact);
        }
    }

    @BeforeEach
    void setup() {
        db.queue = this::queue;
        when(db.work.registerReassignmentBatch(anyLong(), anyLong(), anyInt())).thenAnswer(call ->
                managers(db.tasks.get(call.<Long>getArgument(1)), call.getArgument(2)));
        when(db.work.summarizeBootstrap(anyInt())).thenAnswer(call -> summarize(call.getArgument(0)));
        when(db.work.claimDeliveries(anyString(), anyInt(), anyInt())).thenAnswer(call -> {
            List<DeliveryClaim> result = new ArrayList<>();
            for (var job : jobs.values()) {
                if (job.notification == null && !job.suppressed && job.owner == null
                        && (!job.kind.equals("SUMMARY") || summaryComplete)) {
                    job.owner = call.getArgument(0);
                    result.add(new DeliveryClaim(job.id, ++job.token, 0, false));
                    if (result.size() == call.<Integer>getArgument(1)) {
                        break;
                    }
                }
            }
            return result;
        });
        when(db.work.lockDeliveryTarget(any(), anyString(), anyLong())).thenAnswer(call -> {
            var job = jobs.get(call.<UUID>getArgument(0));
            if (job == null || !call.getArgument(1).equals(job.owner) || job.token != call.<Long>getArgument(2)) {
                return 0;
            }
            locked.add(job.id);
            return 1;
        });
        when(db.work.dispatchDelivery(any(), anyString(), anyLong())).thenAnswer(call -> {
            var job = jobs.get(call.<UUID>getArgument(0));
            if (!locked.remove(job.id) || job.token != call.<Long>getArgument(2) || !call.getArgument(1).equals(job.owner)) {
                return 0;
            }
            if (job.eligible()) {
                job.notification = UUID.randomUUID();
            } else {
                job.suppressed = true;
            }
            job.owner = null;
            if (loseReceipt) {
                loseReceipt = false;
                throw new IllegalStateException("commit result unknown");
            }
            return 1;
        });
        when(db.work.postponeDelivery(any(), anyString(), anyLong(), anyInt())).thenAnswer(call -> {
            var job = jobs.get(call.<UUID>getArgument(0));
            if (!call.getArgument(1).equals(job.owner) || job.token != call.<Long>getArgument(2)) {
                return 0;
            }
            job.owner = null;
            return 1;
        });
    }

    @Test
    void dailyReminderDoesNotRequireASubscriptionOrExcludeThePublishingSteward() {
        db.publish(1, 101, 10, V1);
        long publisher = db.owners.get(1L);
        Set<Long> subscribers = Set.of();
        db.event(11, V2, "PUBLICATION");
        db.analyze(11);
        assertThat(subscribers).doesNotContain(publisher);
        db.failQualification = true;
        assertThat(service.runOnce()).isEqualTo(1);
        assertThat(jobs.values()).allMatch(job -> job.notification == null && !job.suppressed);
        db.failQualification = false;
        assertThat(service.runOnce()).isEqualTo(1);
        assertThat(visible(publisher)).singleElement().satisfies(job -> {
            assertThat(job.read).isNull();
            assertThat(job.token).isEqualTo(2);
            assertThat(job.recipient).isEqualTo(publisher);
        });
    }

    @Test
    void consecutiveChangesTransferRejectionApprovalAndLateHistoryKeepTaskAndNoticeIdentities() {
        db.publish(1, 101, 10, V1);
        db.event(15, V2, "PUBLICATION");
        db.event(18, new Source(1, 11, 1), "APPLICABILITY");
        db.event(21, V3, "PUBLICATION");
        db.analyze(15);
        assertThat(service.runOnce()).isEqualTo(1);
        var first = visible(7).getFirst();
        db.analyze(21);
        assertThat(service.runOnce()).isZero();
        assertThat(visible(7)).containsExactly(first);
        assertThat(first.signal).isEqualTo(21);
        var task = db.tasks.get(101L);
        db.assign(1, 8, 21);
        service.runOnce();
        assertThat(visible(7)).isEmpty();
        var transferred = visible(8).getFirst();
        assertThat(transferred.notification).isNotEqualTo(first.notification);
        assertThat(registry.resolve(transferred.row())).contains(NotificationTarget.answerCardImpact(task.id));
        db.save(101, 21, V3);
        db.actions.add(new Action(101, 21, "IN_REVIEW", 1));
        db.actions.add(new Action(101, 22, "REJECTED", 1));
        assertThat(task.status()).isEqualTo("EDITING");
        db.save(101, 23, V3);
        db.actions.add(new Action(101, 23, "IN_REVIEW", 2));
        db.approve(101, 102, 2, 25, V3);
        db.analyze(18);
        assertThat(service.runOnce()).isZero();
        assertThat(visible(8)).isEmpty();
        assertThat(task.changes.keySet()).containsExactly(15L, 18L, 21L);
        assertThat(task.history).containsExactly("CREATED", "MERGED", "MERGED", "MERGED");
        assertThat(task.relevantActions()).extracting(Action::kind).containsExactly("ASSIGNED", "DRAFT", "IN_REVIEW",
                "REJECTED", "DRAFT", "IN_REVIEW", "APPROVED");
        assertThat(task.completion.round()).isEqualTo(2);
        assertThat(task.status()).isEqualTo("COMPLETED");
        db.event(30, V4, "PUBLICATION");
        db.analyze(30);
        service.runOnce();
        assertThat(db.tasks).hasSize(2);
        assertThat(visible(8)).hasSize(1);
        assertThat(visible(8).getFirst().task.id).isNotEqualTo(task.id);
        assertThat(task.closure).containsEntry(1L, V3);
        assertThat(jobs).hasSize(3);
    }

    @Test
    void readBeforeMergeStartsOneRoundAndLateReadAndTransferBackNeverReactivateIt() {
        db.publish(1, 101, 10, V1);
        db.event(11, V2, "PUBLICATION");
        db.event(12, new Source(1, 11, 1), "APPLICABILITY");
        db.event(14, V3, "PUBLICATION");
        db.analyze(11);
        service.runOnce();
        var old = visible(7).getFirst();
        db.analyze(14);
        markRead(old.notification);
        var firstRead = old.read;
        db.analyze(12);
        assertThat(service.runOnce()).isZero();
        assertThat(visible(7)).containsExactly(old);
        db.event(19, V4, "PUBLICATION");
        db.analyze(19);
        service.runOnce();
        db.now = db.now.plusMinutes(5);
        markRead(old.notification);
        assertThat(old.read).isEqualTo(firstRead);
        var next = visible(7).getFirst();
        assertThat(visible(7)).hasSize(1);
        assertThat(next.read).isNull();
        assertThat(next.notification).isNotEqualTo(old.notification);
        db.assign(1, 8, 20);
        service.runOnce();
        db.assign(1, 7, 22);
        db.assign(1, 7, 23);
        service.runOnce();
        assertThat(visible(8)).isEmpty();
        assertThat(visible(7)).hasSize(1);
        assertThat(visible(7).getFirst().epoch).isEqualTo(2);
        assertThat(visible(7).getFirst().notification).isNotIn(old.notification, next.notification);
        assertThat(jobs).hasSize(4);
    }

    @Test
    void committedBeforeReadButAnalyzedLaterStaysInTheReadRoundEvenWithIdenticalEventTimes() {
        db.publish(1, 101, 10, V1);
        db.event(11, V2, "PUBLICATION");
        db.analyze(11);
        service.runOnce();
        var first = visible(7).getFirst();
        db.event(19, V3, "PUBLICATION");
        markRead(first.notification);
        db.analyze(19);
        assertThat(service.runOnce()).isZero();
        assertThat(visible(7)).containsExactly(first);
        assertThat(first.signal).isEqualTo(19);
        db.event(25, V4, "PUBLICATION");
        markRead(first.notification);
        db.analyze(25);
        assertThat(service.runOnce()).isOne();
        assertThat(visible(7)).singleElement().satisfies(job -> {
            assertThat(job.notification).isNotEqualTo(first.notification);
            assertThat(job.read).isNull();
        });
        assertThat(first.readCut).isEqualTo(19);
    }

    @Test
    void unavailableReplacementDoesNotRemoveTheQualifiedStewardsResponsibility() {
        db.publish(1, 101, 10, V1);
        db.current.put(1L, V2);
        db.scan(1);
        db.event(19, V3, "PUBLICATION");
        db.analyze(19);
        db.save(101, 19, new Source(2, 21, 0));
        var task = db.tasks.get(101L);
        db.refresh(task);
        assertThat(task.blocker).isEqualTo("NO_SOURCE");
        db.tx.summarizeBootstrap();
        drain();
        assertThat(visible(7)).extracting(job -> job.kind).containsExactlyInAnyOrder("REVIEW", "SUMMARY");
        db.disqualified.add(7L);
        assertThat(visible(7)).isEmpty();
    }

    @Test
    void dispatchLocksTargetFirstAndSuppressesAnAlreadyClosedTaskOrLostClaim() {
        db.publish(1, 101, 10, V1);
        db.event(11, V2, "PUBLICATION");
        db.analyze(11);
        var claim = delivery.claim("instance").getFirst();
        db.approve(101, 102, 1, 11, V2);
        delivery.dispatch(claim.deliveryId(), "instance", claim.claimToken());
        var order = inOrder(db.work);
        order.verify(db.work).lockDeliveryTarget(claim.deliveryId(), "instance", 1);
        order.verify(db.work).dispatchDelivery(claim.deliveryId(), "instance", 1);
        assertThat(jobs.get(claim.deliveryId()).suppressed).isTrue();
        assertThat(jobs.get(claim.deliveryId()).notification).isNull();
        assertThatThrownBy(() -> delivery.dispatch(claim.deliveryId(), "other", 2))
                .isInstanceOf(AnswerCardImpactLeaseLost.class);
        verify(db.work, never()).dispatchDelivery(claim.deliveryId(), "other", 2);
    }

    @Test
    void managerBatchesDeduplicateBothGrantsAndRecheckLossRecoveryArchiveAndTransfer() {
        db.publish(1, 101, 10, V1);
        db.event(11, V2, "PUBLICATION");
        db.analyze(11);
        var task = db.tasks.get(101L);
        cardManagers.addAll(List.of(20L, 21L, 22L));
        globalManagers.addAll(List.of(20L, 23L));
        sourceManagers.add(19L);
        db.disqualified.add(7L);
        db.refresh(task);
        assertThat(task.managerCursor).isEqualTo(21);
        failManagers = true;
        assertThatThrownBy(() -> db.refresh(task)).isInstanceOf(IllegalStateException.class);
        assertThat(task.managerCursor).isEqualTo(21);
        failManagers = false;
        db.refresh(task);
        db.refresh(task);
        db.refresh(task);
        cardManagers.remove(21L);
        service.runOnce();
        assertThat(visible(7)).isEmpty();
        assertThat(visible(19)).isEmpty();
        assertThat(visible(21)).isEmpty();
        for (long recipient : List.of(20L, 22L, 23L)) {
            assertThat(visible(recipient)).hasSize(1);
            assertThat(registry.resolve(visible(recipient).getFirst().row())).contains(NotificationTarget.answerCardManagement(9));
        }
        globalManagers.remove(23L);
        assertThat(visible(23)).isEmpty();
        db.disqualified.clear();
        assertThat(visible(20)).isEmpty();
        db.refresh(task);
        db.disqualified.add(7L);
        db.refresh(task);
        service.runOnce();
        assertThat(visible(20).getFirst().epoch).isEqualTo(2);
        db.archived.add(1L);
        assertThat(visible(20)).isEmpty();
        db.refresh(task);
        db.archived.clear();
        db.assign(1, 8, 12);
        service.runOnce();
        assertThat(visible(20)).isEmpty();
        assertThat(visible(8)).hasSize(1);
    }

    @Test
    void historicalScanConcurrentPublicationAndOneSummarySurviveUnknownCommitAndExpireWithOriginalMembers() {
        for (long id = 1; id <= 36; id++) {
            db.publish(id, 100 + id, 10, V1);
        }
        db.current.put(1L, V2);
        db.scan(1);
        db.event(12, V3, "PUBLICATION");
        db.analyze(12);
        for (long id = 2; id <= 36; id++) {
            db.scan(id);
        }
        assertThat(db.tasks).hasSize(36);
        assertThat(db.tx.summarizeBootstrap()).isEqualTo(2);
        drain();
        assertThat(visible(7)).hasSize(36).allMatch(j -> j.kind.equals("REVIEW"));
        while (!summaryComplete) {
            db.tx.summarizeBootstrap();
        }
        loseReceipt = true;
        assertThat(service.runOnce()).isEqualTo(1);
        var summary = visible(7).stream().filter(j -> j.kind.equals("SUMMARY")).findFirst().orElseThrow();
        assertThat(summary.members).hasSize(36);
        assertThat(registry.resolve(summary.row())).contains(NotificationTarget.answerCardImpactList());
        markRead(summary.notification);
        var read = summary.read;
        db.now = db.now.plusDays(1);
        db.tx.summarizeBootstrap();
        assertThat(service.runOnce()).isZero();
        markRead(summary.notification);
        assertThat(summary.read).isEqualTo(read);
        assertThat(visible(7)).hasSize(37);
        db.disqualified.add(7L);
        assertThat(visible(7)).isEmpty();
        db.disqualified.clear();
        for (long id = 1; id <= 36; id++) {
            db.assign(id, 8, 14);
        }
        db.assign(1, 7, 15);
        drain();
        assertThat(visible(7)).hasSize(1).allMatch(j -> j.kind.equals("REVIEW"));
        assertThat(visible(7)).doesNotContain(summary);
    }

    @Test
    void pureHistoryNeverQueuesDailyWorkAndEmptySummaryIsSuppressedAtDelivery() {
        db.publish(1, 101, 10, V1);
        db.current.put(1L, V2);
        db.scan(1);
        db.refresh(db.tasks.get(101L));
        assertThat(jobs).isEmpty();
        db.tx.summarizeBootstrap();
        db.approve(101, 102, 1, 11, V2);
        db.event(15, V3, "PUBLICATION");
        db.analyze(15);
        drain();
        assertThat(jobs.values()).filteredOn(j -> j.kind.equals("SUMMARY")).singleElement()
                .satisfies(j -> assertThat(j.suppressed).isTrue());
        assertThat(visible(7)).hasSize(1).allMatch(j -> j.kind.equals("REVIEW"));
    }

    private void drain() {
        while (service.runOnce() > 0) {
            // 每次使用生产领取上限，直至当前可派生的工作耗尽。
        }
    }

    private void markRead(UUID notification) {
        var job = jobs.values().stream().filter(j -> notification.equals(j.notification)).findFirst().orElseThrow();
        if (job.read == null) {
            job.read = db.now.toInstant();
            job.readCut = db.events.keySet().stream().mapToLong(Long::longValue).max().orElse(0);
        }
    }

    private List<Job> visible(long user) {
        return jobs.values().stream().filter(j -> j.recipient == user && j.notification != null)
                .filter(j -> registry.resolve(j.row()).isPresent()).toList();
    }

    private void queue(Task task) {
        var latest = jobs.values().stream().filter(j -> j.task == task && j.epoch == task.tenure()
                && j.recipient == task.owner() && j.kind.equals("REVIEW")).reduce((prior, next) -> next).orElse(null);
        if (latest == null || latest.read != null && Math.max(latest.signal, latest.readCut) < task.signal) {
            new Job("REVIEW", task, task.owner(), task.tenure(), task.signal);
        } else {
            latest.signal = Math.max(latest.signal, task.signal);
            latest.suppressed = false;
        }
    }

    private int managers(Task task, int limit) {
        if (!"NEEDS_REASSIGN".equals(task.blocker)) {
            return 0;
        }
        var users = new HashSet<>(cardManagers);
        users.addAll(globalManagers);
        var batch = users.stream().filter(id -> id > task.managerCursor).sorted().limit(limit).toList();
        if (failManagers) {
            throw new IllegalStateException("interrupted");
        }
        for (long user : batch) {
            if (jobs.values().stream().noneMatch(j -> j.kind.equals("REASSIGN") && j.task == task
                    && j.epoch == task.epoch && j.recipient == user)) {
                new Job("REASSIGN", task, user, task.epoch, 0);
            }
        }
        task.managerCursor = batch.size() < limit ? 0 : batch.getLast();
        return 1;
    }

    private int summarize(int limit) {
        if (summaryComplete) {
            return 0;
        }
        var batch = db.tasks.values().stream().filter(t -> t.id > summaryCursor && !t.initial.isEmpty()).limit(limit).toList();
        for (var task : batch) {
            var job = jobs.values().stream().filter(j -> j.kind.equals("SUMMARY") && j.recipient == task.owner())
                    .findFirst().orElseGet(() -> new Job("SUMMARY", null, task.owner(), 1, 0));
            job.members.putIfAbsent(task, task.tenure());
            summaryCursor = task.id;
        }
        summaryComplete = batch.size() < limit;
        return batch.size();
    }
}
