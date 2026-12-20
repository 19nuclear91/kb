package com.zhishiku.kb.app.service.impl.answercard;

import com.zhishiku.kb.app.config.AnswerCardImpactProperties;
import com.zhishiku.kb.app.domain.answercard.AnswerCard;
import com.zhishiku.kb.app.domain.dto.answercard.AnswerCardImpactWork;
import com.zhishiku.kb.app.mapper.answercard.AnswerCardImpactWorkMapper;
import com.zhishiku.kb.app.mapper.answercard.AnswerCardMapper;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;
import org.junit.jupiter.api.Test;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.AnnotationTransactionAttributeSource;
import org.springframework.transaction.interceptor.TransactionInterceptor;
import org.springframework.transaction.support.AbstractPlatformTransactionManager;
import org.springframework.transaction.support.DefaultTransactionStatus;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** 用内存租约仓储、可控时间和 Spring 事务拦截器验证初始化恢复，不执行 SQL。 */
class AnswerCardImpactBootstrapTest {
    @Test
    void emptyRunCompletesWithoutCreatingWorkAndRepeatedSchedulingKeepsTheOriginalRun() {
        var memory = new Memory(0);

        memory.service.runOnce();
        memory.service.runOnce();

        assertThat(memory.phase).isEqualTo("DONE");
        assertThat(memory.work).isEmpty();
        assertThat(memory.checked()).isZero();
        assertThat(memory.cursor).isZero();
        assertThat(memory.eventFinished).isTrue();
    }

    @Test
    void fixedCeilingAndUniqueWorkSurviveNewCardsAndRepeatedDiscovery() {
        var memory = new Memory(9, 2, 4, 9);

        assertThat(memory.transactions.discoverBootstrap()).isEqualTo(2);
        assertThat(memory.cursor).isEqualTo(4);
        memory.cardIds.add(12L);
        assertThat(memory.transactions.discoverBootstrap()).isEqualTo(1);
        assertThat(memory.cursor).isEqualTo(9);
        assertThat(memory.transactions.discoverBootstrap()).isZero();
        assertThat(memory.work.keySet()).containsExactlyInAnyOrder(2L, 4L, 9L);
        assertThat(memory.phase).isEqualTo("SCANNING");

        memory.service.runOnce();
        assertThat(memory.checked()).isEqualTo(2);
        assertThat(memory.phase).isEqualTo("SCANNING");
        memory.service.runOnce();
        memory.service.runOnce();

        assertThat(memory.checked()).isEqualTo(3);
        assertThat(memory.initialized).containsExactlyInAnyOrder(2L, 4L, 9L);
        assertThat(memory.phase).isEqualTo("DONE");
        assertThat(memory.work).hasSize(3);
    }

    @Test
    void failedDiscoveryRollsBackCursorAndWorkWhileRealtimeProcessingContinues() {
        var memory = new Memory(8, 2, 8);
        memory.failDiscovery = true;

        memory.service.runOnce();

        assertThat(memory.cursor).isZero();
        assertThat(memory.work).isEmpty();
        assertThat(memory.discoveryFailed).isTrue();
        assertThat(memory.phase).isEqualTo("SCANNING");
        assertThat(memory.eventFinished).isTrue();

        memory.service.runOnce();
        assertThat(memory.discoveryFailed).isFalse();
        assertThat(memory.checked()).isEqualTo(2);
        assertThat(memory.phase).isEqualTo("DONE");
        memory.service.runOnce();
        assertThat(memory.phase).isEqualTo("DONE");
        assertThat(memory.initialized).hasSize(2);
    }

    @Test
    void failedCardRollsBackItsEffectsAndBlocksCompletionUntilItsRetryIsDue() {
        var memory = new Memory(8, 2, 8);
        memory.failFinishCard = 2;

        memory.service.runOnce();

        assertThat(memory.initialized).containsExactly(8L);
        assertThat(memory.checked()).isEqualTo(1);
        assertThat(memory.work.get(2L).attempts()).isEqualTo(1);
        assertThat(memory.work.get(2L).errorClass()).isEqualTo("CARD_CHECK_FAILED");
        assertThat(memory.work.get(2L).owner()).isNull();
        assertThat(memory.eventFinished).isTrue();
        memory.service.runOnce();
        assertThat(memory.phase).isEqualTo("SCANNING");
        assertThat(memory.checked()).isEqualTo(1);

        memory.now = memory.now.plusSeconds(30);
        memory.service.runOnce();
        memory.service.runOnce();

        assertThat(memory.checked()).isEqualTo(2);
        assertThat(memory.initialized).containsExactlyInAnyOrder(2L, 8L);
        assertThat(memory.work.get(2L).attempts()).isZero();
        assertThat(memory.work.get(2L).errorClass()).isNull();
        assertThat(memory.phase).isEqualTo("DONE");
    }

    @Test
    void expiredLeaseCanBeTakenOverAndTheOldExecutionCannotFinishOrPostponeIt() {
        var memory = new Memory(8, 8);
        memory.transactions.discoverBootstrap();
        var oldClaim = memory.transactions.claimBootstrap("old").getFirst();
        memory.now = memory.now.plusSeconds(60);

        assertThatThrownBy(() -> memory.transactions.initializeCard(oldClaim, "old"))
                .isInstanceOf(AnswerCardImpactLeaseLost.class);
        assertThatThrownBy(() -> memory.transactions.postponeBootstrap(oldClaim, "old"))
                .isInstanceOf(AnswerCardImpactLeaseLost.class);
        var newClaim = memory.transactions.claimBootstrap("new").getFirst();
        assertThat(newClaim.takeover()).isTrue();
        assertThat(newClaim.claimToken()).isGreaterThan(oldClaim.claimToken());
        assertThatThrownBy(() -> memory.transactions.postponeBootstrap(oldClaim, "old"))
                .isInstanceOf(AnswerCardImpactLeaseLost.class);
        assertThatThrownBy(() -> memory.transactions.initializeCard(oldClaim, "old"))
                .isInstanceOf(AnswerCardImpactLeaseLost.class);

        memory.transactions.initializeCard(newClaim, "new");

        assertThat(memory.checked()).isEqualTo(1);
        assertThat(memory.work.get(8L).attempts()).isZero();
        assertThat(memory.initialized).containsExactly(8L);
        assertThat(memory.phase).isEqualTo("SUMMARIZING");
    }

    @Test
    void interruptedSummaryKeepsItsPhaseAndRetriesWithoutRecheckingCards() {
        var memory = new Memory(8, 8);
        memory.phase = "SUMMARIZING";
        memory.work.put(8L, new Work(8, null, 1, memory.now, 0, true, null));
        memory.initialized.add(8L);
        memory.summaryTasks.put(41L, new SummaryTask(41, 7, 3, true));
        memory.failSummary = true;

        memory.service.runOnce();

        assertThat(memory.phase).isEqualTo("SUMMARIZING");
        assertThat(memory.summaryFailed).isTrue();
        assertThat(memory.checked()).isEqualTo(1);
        assertThat(memory.summaryDeliveries).isEmpty();
        assertThat(memory.summaryMembers).isEmpty();
        assertThat(memory.eventFinished).isTrue();
        memory.service.runOnce();
        memory.service.runOnce();

        assertThat(memory.phase).isEqualTo("DONE");
        assertThat(memory.summaryFailed).isFalse();
        assertThat(memory.initialized).containsExactly(8L);
        assertThat(memory.checked()).isEqualTo(1);
        assertThat(memory.summaryDeliveries).containsOnlyKeys(7L);
        assertThat(memory.summaryMembers).containsEntry(41L, new SummaryMember(7L, 3L));
    }

    @Test
    void summaryRegistersThirtySixMembersAcrossBatchesAndDeduplicatesByRecipient() {
        var memory = new Memory(0);
        memory.phase = "SUMMARIZING";
        for (long taskId = 1; taskId <= 36; taskId++) {
            memory.summaryTasks.put(taskId, new SummaryTask(taskId, 7, 4, true));
        }
        memory.summaryTasks.put(37L, new SummaryTask(37, 8, 2, true));
        memory.summaryTasks.put(38L, new SummaryTask(38, 8, 2, true));
        memory.summaryTasks.put(39L, new SummaryTask(39, 9, 1, false));
        memory.summaryTasks.put(40L, new SummaryTask(40, 10, 1, false));

        int batches = 0;
        while (!"DONE".equals(memory.phase) && batches < 30) {
            memory.transactions.summarizeBootstrap();
            batches++;
        }

        assertThat(memory.phase).isEqualTo("DONE");
        assertThat(batches).isEqualTo(21);
        assertThat(memory.summaryDeliveries).containsOnlyKeys(7L, 8L);
        assertThat(memory.summaryMembers).hasSize(38);
        assertThat(memory.summaryMembers.values()).filteredOn(member -> member.recipient() == 7L).hasSize(36);
        assertThat(memory.summaryMembers.values()).filteredOn(member -> member.recipient() == 8L).hasSize(2);
        assertThat(memory.summaryMembers.values()).allMatch(member -> member.tenure() > 0);

        assertThat(memory.transactions.summarizeBootstrap()).isZero();
        assertThat(memory.summaryDeliveries).hasSize(2);
        assertThat(memory.summaryMembers).hasSize(38);
    }

    @Test
    void reassignmentBeforeItsSummaryBatchUsesTheNewTenureAndDoesNotExtendOldMembers() {
        var memory = new Memory(0);
        memory.phase = "SUMMARIZING";
        memory.summaryTasks.put(1L, new SummaryTask(1, 7, 4, true));
        memory.summaryTasks.put(2L, new SummaryTask(2, 7, 4, true));
        memory.summaryTasks.put(3L, new SummaryTask(3, 7, 4, true));

        memory.transactions.summarizeBootstrap();
        memory.summaryTasks.put(3L, new SummaryTask(3, 8, 5, true));
        memory.transactions.summarizeBootstrap();

        assertThat(memory.phase).isEqualTo("DONE");
        assertThat(memory.summaryDeliveries).containsOnlyKeys(7L, 8L);
        assertThat(memory.summaryMembers).containsEntry(1L, new SummaryMember(7L, 4L));
        assertThat(memory.summaryMembers).containsEntry(2L, new SummaryMember(7L, 4L));
        assertThat(memory.summaryMembers).containsEntry(3L, new SummaryMember(8L, 5L));
        assertThat(memory.summaryMembers).doesNotContainKey(4L);
    }

    @Test
    void pausingAndResumingInitializationPreservesFailedWorkAndItsRetryIdentity() {
        var memory = new Memory(8, 8);
        memory.failFinishCard = 8;
        memory.service.runOnce();
        var failed = memory.work.get(8L);
        memory.properties.setInitializationEnabled(false);
        memory.now = memory.now.plusSeconds(900);

        memory.service.runOnce();

        assertThat(memory.work.get(8L)).isEqualTo(failed);
        assertThat(memory.checked()).isZero();
        memory.properties.setInitializationEnabled(true);
        memory.service.runOnce();

        assertThat(memory.phase).isEqualTo("DONE");
        assertThat(memory.checked()).isEqualTo(1);
        assertThat(memory.work).hasSize(1);
        assertThat(memory.work.get(8L).token()).isGreaterThan(failed.token());
    }

    @Test
    void realtimeEventFailureKeepsItsCursorUntilBackoffExpiresThenResumesWithANewClaim() {
        var memory = new Memory(0);
        memory.failEventCandidates = true;

        memory.service.runOnce();

        assertThat(memory.phase).isEqualTo("DONE");
        assertThat(memory.eventFinished).isFalse();
        assertThat(memory.eventCursor).isZero();
        assertThat(memory.eventAttempts).isEqualTo(1);
        assertThat(memory.eventOwner).isNull();
        assertThat(memory.eventErrorClass).isEqualTo("ANALYSIS_FAILED");
        long failedToken = memory.eventToken;

        memory.service.runOnce();
        assertThat(memory.eventFinished).isFalse();
        assertThat(memory.eventToken).isEqualTo(failedToken);
        memory.now = memory.now.plusSeconds(30);
        memory.service.runOnce();

        assertThat(memory.eventFinished).isTrue();
        assertThat(memory.eventToken).isGreaterThan(failedToken);
        assertThat(memory.eventAttempts).isZero();
        assertThat(memory.eventErrorClass).isNull();
        assertThat(memory.eventCursor).isZero();
    }

    @Test
    void expiredRealtimeClaimCannotCommitOrPostponeAndASecondOwnerTakesItOver() {
        var memory = new Memory(0);
        var oldClaim = memory.transactions.claim("old-event-owner").getFirst();
        memory.now = memory.now.plusSeconds(60);

        assertThatThrownBy(() -> memory.transactions.batch(oldClaim, "old-event-owner"))
                .isInstanceOf(AnswerCardImpactLeaseLost.class);
        assertThatThrownBy(() -> memory.transactions.postpone(oldClaim, "old-event-owner"))
                .isInstanceOf(AnswerCardImpactLeaseLost.class);
        assertThat(memory.eventFinished).isFalse();
        assertThat(memory.eventCursor).isZero();

        memory.service.runOnce();

        assertThat(memory.eventFinished).isTrue();
        assertThat(memory.eventToken).isGreaterThan(oldClaim.claimToken());
        assertThat(memory.eventCursor).isZero();
    }

    @Test
    void pausingRealtimeAnalysisKeepsTheQueuedEventAndResumeProcessesIt() {
        var memory = new Memory(0);
        memory.properties.setAnalysisEnabled(false);

        memory.service.runOnce();

        assertThat(memory.phase).isEqualTo("DONE");
        assertThat(memory.eventFinished).isFalse();
        assertThat(memory.eventToken).isZero();

        memory.properties.setAnalysisEnabled(true);
        memory.service.runOnce();

        assertThat(memory.eventFinished).isTrue();
        assertThat(memory.eventToken).isEqualTo(1);
    }

    private record Work(
            long cardId,
            String owner,
            long token,
            OffsetDateTime due,
            int attempts,
            boolean finished,
            String errorClass
    ) {
    }

    private record SummaryTask(
            long taskId,
            long recipient,
            long tenure,
            boolean eligible
    ) {
    }

    private record SummaryMember(
            long recipient,
            long tenure
    ) {
    }

    private static final class Memory {
        private final AnswerCardImpactWorkMapper mapper = mock(AnswerCardImpactWorkMapper.class);
        private final AnswerCardMapper cards = mock(AnswerCardMapper.class);
        private final AnswerCardImpactProperties properties = new AnswerCardImpactProperties();
        private final Set<Long> cardIds = new TreeSet<>();
        private final Map<Long, Work> work = new HashMap<>();
        private final Set<Long> initialized = new HashSet<>();
        private final Map<Long, SummaryTask> summaryTasks = new HashMap<>();
        private final Map<Long, Long> summaryDeliveries = new HashMap<>();
        private final Map<Long, SummaryMember> summaryMembers = new HashMap<>();
        private final long ceiling;
        private final AnswerCardImpactTransaction transactions;
        private final AnswerCardImpactAnalysisService service;
        private OffsetDateTime now = OffsetDateTime.parse("2026-12-19T12:00:00+08:00");
        private String phase = "SCANNING";
        private long cursor;
        private boolean discoveryFailed;
        private boolean summaryFailed;
        private boolean eventFinished;
        private String eventOwner;
        private long eventToken;
        private long eventCursor;
        private int eventAttempts;
        private OffsetDateTime eventDue = now;
        private String eventErrorClass;
        private boolean failEventCandidates;
        private boolean failDiscovery;
        private long failFinishCard;
        private boolean failSummary;

        private Memory(long ceiling, long... ids) {
            this.ceiling = ceiling;
            for (long id : ids) {
                cardIds.add(id);
            }
            properties.setCandidateBatchSize(2);
            properties.setClaimLimit(2);
            properties.setQualificationEnabled(false);
            configure();
            var proxy = new ProxyFactory(new AnswerCardImpactTransaction(mapper, cards, properties));
            proxy.addAdvice(new TransactionInterceptor(new MemoryTransactions(), new AnnotationTransactionAttributeSource()));
            transactions = (AnswerCardImpactTransaction) proxy.getProxy();
            service = new AnswerCardImpactAnalysisService(transactions, properties);
        }

        private void configure() {
            when(mapper.discoverBootstrap(anyInt())).thenAnswer(call -> discover(call.getArgument(0)));
            when(mapper.lockBootstrapState()).thenReturn(1L);
            when(mapper.advanceBootstrapPhase()).thenAnswer(call -> {
                if ("SCANNING".equals(phase) && !discoveryFailed && cursor >= ceiling
                        && work.values().stream().allMatch(Work::finished)) {
                    phase = "SUMMARIZING";
                    cursor = 0;
                    return 1;
                }
                return 0;
            });
            when(mapper.failBootstrapDiscovery()).thenAnswer(call -> {
                discoveryFailed = "SCANNING".equals(phase);
                return discoveryFailed ? 1 : 0;
            });
            when(mapper.failBootstrapSummary()).thenAnswer(call -> {
                summaryFailed = "SUMMARIZING".equals(phase);
                return summaryFailed ? 1 : 0;
            });
            when(mapper.claimBootstrap(anyString(), anyInt(), anyInt())).thenAnswer(call ->
                    claim(call.getArgument(0), call.getArgument(1), call.getArgument(2)));
            when(mapper.lockBootstrapClaim(anyLong(), anyLong(), anyString(), anyLong())).thenAnswer(call -> {
                long cardId = call.getArgument(1);
                return owned(cardId, call.getArgument(2), call.getArgument(3), true) ? cardId : null;
            });
            when(cards.lockCard(anyLong())).thenAnswer(call -> new AnswerCard(call.getArgument(0), 3, 1,
                    8L, null, now));
            when(mapper.initializeCard(anyLong())).thenAnswer(call -> initialized.add(call.getArgument(0)) ? 1 : 0);
            when(mapper.finishBootstrapCard(anyLong(), anyLong(), anyString(), anyLong())).thenAnswer(call -> {
                long cardId = call.getArgument(1);
                if (!owned(cardId, call.getArgument(2), call.getArgument(3), true)) {
                    return 0;
                }
                var current = work.get(cardId);
                work.put(cardId, new Work(cardId, null, current.token(), now, 0, true, null));
                if (failFinishCard == cardId) {
                    failFinishCard = 0;
                    throw new IllegalStateException("private card details");
                }
                return 1;
            });
            when(mapper.postponeBootstrap(anyLong(), anyLong(), anyString(), anyLong(), anyInt())).thenAnswer(call -> {
                long cardId = call.getArgument(1);
                if (!owned(cardId, call.getArgument(2), call.getArgument(3), true)) {
                    return 0;
                }
                var current = work.get(cardId);
                work.put(cardId, new Work(cardId, null, current.token(), now.plusSeconds((int) call.getArgument(4)),
                        current.attempts() + 1, false, "CARD_CHECK_FAILED"));
                return 1;
            });
            when(mapper.summarizeBootstrap(anyInt())).thenAnswer(call -> {
                if (!"SUMMARIZING".equals(phase)) {
                    return 0;
                }
                int limit = call.getArgument(0);
                var batch = summaryTasks.values().stream().filter(task -> task.taskId() > cursor)
                        .sorted(Comparator.comparingLong(SummaryTask::taskId)).limit(limit).toList();
                int inserted = 0;
                for (var task : batch) {
                    if (!task.eligible()) {
                        continue;
                    }
                    summaryDeliveries.computeIfAbsent(task.recipient(), recipient -> recipient);
                    if (summaryMembers.putIfAbsent(task.taskId(), new SummaryMember(task.recipient(), task.tenure())) == null) {
                        inserted++;
                    }
                }
                if (!batch.isEmpty()) {
                    cursor = batch.getLast().taskId();
                }
                if (batch.size() < limit) {
                    phase = "DONE";
                }
                summaryFailed = false;
                if (failSummary) {
                    failSummary = false;
                    throw new IllegalStateException("private summary details");
                }
                return inserted;
            });
            when(mapper.claim(anyString(), anyInt(), anyInt())).thenAnswer(call -> {
                String owner = call.getArgument(0);
                int limit = call.getArgument(1);
                int leaseSeconds = call.getArgument(2);
                if (eventFinished || eventDue.isAfter(now) || limit < 1) {
                    return List.of();
                }
                boolean takeover = eventOwner != null;
                eventOwner = owner;
                eventToken++;
                eventDue = now.plusSeconds(leaseSeconds);
                return List.of(new AnswerCardImpactWork.Claim(100, 31, eventCursor, eventToken,
                        eventAttempts, takeover));
            });
            when(mapper.lockClaim(anyLong(), anyLong(), anyString(), anyLong())).thenAnswer(call -> {
                long workId = call.getArgument(0);
                long eventPosition = call.getArgument(1);
                String owner = call.getArgument(2);
                long token = call.getArgument(3);
                return workId == 100 && eventPosition == 31 && !eventFinished && Objects.equals(owner, eventOwner)
                        && token == eventToken && eventDue.isAfter(now) ? eventCursor : null;
            });
            when(mapper.event(31)).thenAnswer(call -> new AnswerCardImpactWork.SourceEvent(31, 15, 21, 0,
                    "PUBLICATION", now));
            when(mapper.candidates(anyLong(), anyLong(), anyInt())).thenAnswer(call -> {
                if (failEventCandidates) {
                    failEventCandidates = false;
                    throw new IllegalStateException("private source event details");
                }
                return List.of();
            });
            when(mapper.advance(anyLong(), anyString(), anyLong(), anyLong(), anyBoolean(), anyInt())).thenAnswer(call -> {
                String owner = call.getArgument(1);
                long token = call.getArgument(2);
                long next = call.getArgument(3);
                boolean finished = call.getArgument(4);
                int leaseSeconds = call.getArgument(5);
                if (eventFinished || !Objects.equals(owner, eventOwner) || token != eventToken || !eventDue.isAfter(now)) {
                    return 0;
                }
                eventCursor = next;
                eventFinished = finished;
                eventOwner = finished ? null : owner;
                eventDue = finished ? now : now.plusSeconds(leaseSeconds);
                if (finished) {
                    eventAttempts = 0;
                    eventErrorClass = null;
                }
                return 1;
            });
            when(mapper.postpone(anyLong(), anyString(), anyLong(), anyInt())).thenAnswer(call -> {
                String owner = call.getArgument(1);
                long token = call.getArgument(2);
                int delay = call.getArgument(3);
                if (eventFinished || !Objects.equals(owner, eventOwner) || token != eventToken || !eventDue.isAfter(now)) {
                    return 0;
                }
                eventOwner = null;
                eventDue = now.plusSeconds(delay);
                eventAttempts++;
                eventErrorClass = "ANALYSIS_FAILED";
                return 1;
            });
        }

        private int discover(int limit) {
            if (!"SCANNING".equals(phase)) {
                return 0;
            }
            var batch = cardIds.stream().filter(id -> id > cursor && id <= ceiling).limit(limit).toList();
            int inserted = 0;
            for (long cardId : batch) {
                if (work.putIfAbsent(cardId, new Work(cardId, null, 0, now, 0, false, null)) == null) {
                    inserted++;
                }
            }
            cursor = batch.size() < limit ? ceiling : batch.getLast();
            discoveryFailed = false;
            if (failDiscovery) {
                failDiscovery = false;
                throw new IllegalStateException("private discovery details");
            }
            return inserted;
        }

        private List<AnswerCardImpactWork.BootstrapClaim> claim(String owner, int limit, int leaseSeconds) {
            if (!"SCANNING".equals(phase)) {
                return List.of();
            }
            var due = work.values().stream().filter(item -> !item.finished() && !item.due().isAfter(now))
                    .sorted(Comparator.comparing(Work::due).thenComparingLong(Work::cardId)).limit(limit).toList();
            var claims = new ArrayList<AnswerCardImpactWork.BootstrapClaim>();
            for (var item : due) {
                var next = new Work(item.cardId(), owner, item.token() + 1, now.plusSeconds(leaseSeconds),
                        item.attempts(), false, item.errorClass());
                work.put(item.cardId(), next);
                claims.add(new AnswerCardImpactWork.BootstrapClaim(item.cardId(), item.cardId(), next.token(),
                        item.attempts(), item.owner() != null));
            }
            return claims;
        }

        private boolean owned(long cardId, String owner, long token, boolean requireLive) {
            var current = work.get(cardId);
            return current != null && !current.finished() && Objects.equals(owner, current.owner())
                    && current.token() == token && (!requireLive || current.due().isAfter(now));
        }

        private long checked() {
            return work.values().stream().filter(Work::finished).count();
        }

        private final class MemoryTransactions extends AbstractPlatformTransactionManager {
            @Override
            protected Object doGetTransaction() {
                var savedWork = new HashMap<>(work);
                var savedInitialized = new HashSet<>(initialized);
                String savedPhase = phase;
                long savedCursor = cursor;
                var savedSummaryDeliveries = new HashMap<>(summaryDeliveries);
                var savedSummaryMembers = new HashMap<>(summaryMembers);
                boolean savedDiscoveryFailed = discoveryFailed;
                boolean savedSummaryFailed = summaryFailed;
                boolean savedEventFinished = eventFinished;
                String savedEventOwner = eventOwner;
                long savedEventToken = eventToken;
                long savedEventCursor = eventCursor;
                int savedEventAttempts = eventAttempts;
                OffsetDateTime savedEventDue = eventDue;
                String savedEventErrorClass = eventErrorClass;
                return (Runnable) () -> {
                    work.clear();
                    work.putAll(savedWork);
                    initialized.clear();
                    initialized.addAll(savedInitialized);
                    phase = savedPhase;
                    cursor = savedCursor;
                    summaryDeliveries.clear();
                    summaryDeliveries.putAll(savedSummaryDeliveries);
                    summaryMembers.clear();
                    summaryMembers.putAll(savedSummaryMembers);
                    discoveryFailed = savedDiscoveryFailed;
                    summaryFailed = savedSummaryFailed;
                    eventFinished = savedEventFinished;
                    eventOwner = savedEventOwner;
                    eventToken = savedEventToken;
                    eventCursor = savedEventCursor;
                    eventAttempts = savedEventAttempts;
                    eventDue = savedEventDue;
                    eventErrorClass = savedEventErrorClass;
                };
            }

            @Override
            protected void doBegin(Object transaction, TransactionDefinition definition) {
                assertThat(definition.getTimeout()).isEqualTo(10);
            }

            @Override
            protected void doCommit(DefaultTransactionStatus status) {
            }

            @Override
            protected void doRollback(DefaultTransactionStatus status) {
                ((Runnable) status.getTransaction()).run();
            }
        }
    }
}
