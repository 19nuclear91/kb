package com.zhishiku.kb.app.service.impl.answercard;

import com.zhishiku.kb.app.config.AnswerCardImpactProperties;
import com.zhishiku.kb.app.domain.answercard.AnswerCard;
import com.zhishiku.kb.app.domain.dto.answercard.AnswerCardDates;
import com.zhishiku.kb.app.domain.dto.answercard.AnswerCardImpactWork;
import com.zhishiku.kb.app.domain.dto.answercard.AnswerCardSourceFact;
import com.zhishiku.kb.app.mapper.answercard.AnswerCardImpactWorkMapper;
import com.zhishiku.kb.app.mapper.answercard.AnswerCardMapper;
import com.zhishiku.kb.app.service.answercard.AnswerCardFailure;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.Consumer;
import org.mockito.stubbing.Answer;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** 进程内事实仓储。事件时间故意相同，只有位置、原绑定和批准记录能决定归属。 */
final class ImpactMemory {
    static final long CUT = 10;
    static final OffsetDateTime TIME = OffsetDateTime.parse("2026-12-19T15:59:00Z");
    static final AnswerCardDates OPEN = new AnswerCardDates(null, "UNDECLARED", null);
    final AnswerCardImpactWorkMapper work = mock(AnswerCardImpactWorkMapper.class);
    final AnswerCardMapper cards = mock(AnswerCardMapper.class);
    final AnswerCardImpactProperties properties = new AnswerCardImpactProperties();
    final AnswerCardImpactTransaction tx = new AnswerCardImpactTransaction(work, cards, properties);
    final Map<Long, Long> published = new HashMap<>();
    final Map<Long, Long> owners = new HashMap<>();
    final Map<Long, Long> tenures = new HashMap<>();
    final Map<Long, Publication> revisions = new TreeMap<>();
    final Map<Long, Task> tasks = new LinkedHashMap<>();
    final Map<Long, Source> current = new HashMap<>();
    final Map<Long, AnswerCardDates> dates = new HashMap<>();
    final Map<Long, AnswerCardImpactWork.SourceEvent> events = new TreeMap<>();
    final Map<Long, Long> cursors = new HashMap<>();
    final List<Long> locks = new ArrayList<>();
    final Set<Long> archived = new HashSet<>();
    final Set<Long> disqualified = new HashSet<>();
    final Map<Long, Draft> drafts = new HashMap<>();
    final List<Action> actions = new ArrayList<>();
    final Map<Long, Approval> approvals = new HashMap<>();
    final Map<Long, Long> firstPointer = new HashMap<>();
    final Map<Long, Long> applicability = new HashMap<>();
    OffsetDateTime now = TIME.plusSeconds(30);
    Consumer<Task> queue = task -> {
    };
    Runnable beforeLock;
    boolean failQualification;

    record Source(
            long document,
            long version,
            long revision
    ) {
    }

    record Publication(
            long card,
            long id,
            long lower,
            boolean baseline,
            List<Source> sources
    ) {
    }

    record Approval(
            long card,
            long base,
            long revision,
            long round,
            long responsible,
            long upper,
            boolean approved
    ) {
    }

    record Action(
            long base,
            long cut,
            String kind,
            long round
    ) {
    }

    record Draft(
            long cut,
            List<Source> selected,
            boolean complete,
            AnswerCardDates period
    ) {
    }

    final class Task {
        final long id = tasks.size() + 1L;
        final Publication base;
        final OffsetDateTime created = now;
        final Map<Long, Source> initial = new TreeMap<>();
        final Map<Long, Source> changes = new TreeMap<>();
        final List<String> history = new ArrayList<>(List.of("CREATED"));
        Map<Long, Source> closure = Map.of();
        Approval completion;
        String blocker;
        long signal;
        long epoch;
        long managerCursor;

        Task(Publication base) {
            this.base = base;
        }

        long owner() {
            return completion == null ? owners.get(base.card()) : completion.responsible();
        }

        long tenure() {
            return tenures.getOrDefault(base.card(), 0L);
        }

        List<Action> relevantActions() {
            long start = initial.isEmpty() ? changes.keySet().iterator().next() : CUT;
            return actions.stream().filter(a -> a.base() == base.id() && a.cut() >= start
                    && (completion == null || a.cut() <= completion.upper())).toList();
        }

        boolean affected(long document, long cut) {
            return initial.containsKey(document) || changes.entrySet().stream()
                    .anyMatch(e -> e.getKey() <= cut && e.getValue().document() == document);
        }

        String status() {
            if (completion != null) {
                return "COMPLETED";
            }
            if (blocker != null) {
                return "BLOCKED";
            }
            var draft = drafts.get(base.id());
            if (draft == null || base.sources().stream().noneMatch(s -> affected(s.document(), draft.cut())
                    && !draft.selected().contains(s))) {
                return "PENDING";
            }
            return frozen() ? "IN_REVIEW" : "EDITING";
        }

        boolean frozen() {
            var rounds = actions.stream().filter(a -> a.base() == base.id() && !a.kind().equals("ASSIGNED")).toList();
            return !rounds.isEmpty() && rounds.getLast().kind().equals("IN_REVIEW");
        }

        boolean reviewSourceChanged() {
            return frozen() && drafts.get(base.id()).selected().stream().anyMatch(s -> !s.equals(current.get(s.document())));
        }

        String reason() {
            if (failQualification) {
                throw new IllegalStateException("qualification unavailable");
            }
            if (archived.contains(base.card())) {
                return "ARCHIVED";
            }
            if (disqualified.contains(owner())) {
                return "NEEDS_REASSIGN";
            }
            var draft = drafts.get(base.id());
            if (draft == null || !draft.complete() || draft.selected().isEmpty()
                    || initial.isEmpty() && changes.keySet().stream().noneMatch(p -> p <= draft.cut())) {
                return null;
            }
            return draft.selected().stream().anyMatch(s -> usable(s, draft.period())) ? null : "NO_SOURCE";
        }

        void complete(Approval evidence, Map<Long, Source> targets) {
            if (completion != null || !evidence.approved() || evidence.card() != base.card()
                    || evidence.base() != base.id() || evidence.responsible() != owner()
                    || !evidence.equals(approvals.get(evidence.round())) || targets.size() != base.sources().size()
                    || base.sources().stream().anyMatch(s -> !Objects.equals(targets.get(s.document()), current.get(s.document())))) {
                throw new IllegalStateException("invalid closure");
            }
            completion = evidence;
            closure = Map.copyOf(targets);
            blocker = null;
        }
    }

    ImpactMemory() {
        properties.setCandidateBatchSize(2);
        properties.setQualificationLimit(2);
        when(cards.lockCard(anyLong())).thenAnswer(call -> {
            long card = call.getArgument(0);
            locks.add(card);
            if (beforeLock != null) {
                var action = beforeLock;
                beforeLock = null;
                action.run();
            }
            return new AnswerCard(card, 9, 1, published.get(card), null, TIME);
        });
        when(work.lockClaim(anyLong(), anyLong(), anyString(), anyLong()))
                .thenAnswer(call -> cursors.getOrDefault(call.<Long>getArgument(1), 0L));
        when(work.event(anyLong())).thenAnswer(call -> events.get(call.<Long>getArgument(0)));
        when(work.candidates(anyLong(), anyLong(), anyInt())).thenAnswer(call -> candidates(
                call.getArgument(0), call.getArgument(1), call.getArgument(2)));
        when(work.advance(anyLong(), anyString(), anyLong(), anyLong(), anyBoolean(), anyInt())).thenAnswer(call -> {
            cursors.put(call.getArgument(0), call.getArgument(3));
            return 1;
        });
        when(work.lockBootstrapClaim(anyLong(), anyLong(), anyString(), anyLong()))
                .thenAnswer((Answer<Long>) call -> call.getArgument(0));
        when(work.lockBootstrapState()).thenReturn(1L);
        when(work.finishBootstrapCard(anyLong(), anyLong(), anyString(), anyLong())).thenReturn(1);
        when(work.initializeCard(anyLong())).thenAnswer(call -> initialize(call.getArgument(0)));
        when(work.merge(any())).thenAnswer(call -> merge(call.getArgument(0)));
        when(work.queueReview(anyLong(), anyLong())).thenAnswer(call -> {
            var task = tasks.get(call.<Long>getArgument(1));
            if (task != null && task.completion == null && (task.blocker == null || "NO_SOURCE".equals(task.blocker))
                    && task.signal > 0) {
                queue.accept(task);
                return 1;
            }
            return 0;
        });
        when(work.refreshBlocker(anyLong(), anyLong())).thenAnswer(call -> {
            var task = tasks.get(call.<Long>getArgument(1));
            if (task == null || task.completion != null) {
                return 0;
            }
            String reason = task.reason();
            if (!Objects.equals(task.blocker, reason)) {
                task.blocker = reason;
                task.history.add(reason == null ? "RECOVERED" : "BLOCKED:" + reason);
                if (reason != null) {
                    task.epoch++;
                    task.managerCursor = 0;
                }
            }
            return 1;
        });
    }

    void publish(long card, long id, long lower, Source... sources) {
        revisions.put(id, new Publication(card, id, lower, lower == CUT, List.of(sources)));
        published.put(card, id);
        owners.putIfAbsent(card, 7L);
        for (var source : sources) {
            current.putIfAbsent(source.document(), source);
            applicability.putIfAbsent(source.version(), source.revision());
        }
    }

    void event(long position, Source target, String kind) {
        events.put(position, new AnswerCardImpactWork.SourceEvent(position, target.document(), target.version(),
                target.revision(), kind, TIME));
        var prior = current.get(target.document());
        if (kind.equals("PUBLICATION") && !firstPointer.containsKey(target.document())) {
            firstPointer.put(target.document(), prior == null ? null : prior.version());
        }
        applicability.put(target.version(), target.revision());
        if (kind.equals("PUBLICATION") || prior != null && prior.version() == target.version()) {
            current.put(target.document(), target);
        }
    }

    boolean page(long position) {
        return tx.batch(new AnswerCardImpactWork.Claim(position, position, 0, 1, 0, false), "analysis");
    }

    void analyze(long position) {
        while (!page(position)) {
            // 每次调用只处理两张卡片，续页使用仓储已提交的游标。
        }
    }

    void scan(long card) {
        tx.initializeCard(new AnswerCardImpactWork.BootstrapClaim(card, card, 1, 0, false), "scan");
    }

    void refresh(Task task) {
        tx.refreshQualification(new AnswerCardImpactWork.Candidate(task.base.card(), task.base.id()));
    }

    void save(long base, long cut, Source... sources) {
        drafts.put(base, new Draft(cut, List.of(sources), true, OPEN));
        actions.add(new Action(base, cut, "DRAFT", 0));
    }

    void assign(long card, long owner, long cut) {
        if (owners.get(card) == owner) {
            return;
        }
        owners.put(card, owner);
        tenures.merge(card, 1L, Long::sum);
        long base = published.get(card);
        actions.add(new Action(base, cut, "ASSIGNED", 0));
        var task = tasks.get(base);
        if (task != null) {
            task.signal = Math.max(task.signal, cut);
            refresh(task);
        }
    }

    void approve(long base, long revision, long round, long upper, Source... selected) {
        var original = revisions.get(base);
        var task = tasks.get(base);
        if (task != null && task.reviewSourceChanged()) {
            throw new IllegalStateException("stale review");
        }
        var decision = new Approval(original.card(), base, revision, round, owners.get(original.card()), upper, true);
        approvals.put(round, decision);
        if (task != null) {
            Map<Long, Source> targets = new HashMap<>();
            original.sources().forEach(s -> targets.put(s.document(), current.get(s.document())));
            task.complete(decision, targets);
        }
        actions.add(new Action(base, upper, "APPROVED", round));
        publish(original.card(), revision, upper, selected);
    }

    private boolean usable(Source source, AnswerCardDates period) {
        var version = current.get(source.document());
        if (version == null) {
            return false;
        }
        var date = dates.getOrDefault(version.version(), OPEN);
        var fact = new AnswerCardSourceFact(source.document(), version.version(), 9, "依据", 1, version.version(),
                version.revision(), date.effectiveFrom(), date.untilKind(), date.effectiveUntil());
        try {
            AnswerCardRules.requireFutureIntersection(period, List.of(fact), AnswerCardReadServiceImpl.date(now));
            return true;
        } catch (AnswerCardFailure failure) {
            if (!"NO_APPLICABLE_DATE".equals(failure.reason())) {
                throw failure;
            }
            return false;
        }
    }

    private int initialize(long card) {
        var base = revisions.get(published.getOrDefault(card, -1L));
        if (base == null || !base.baseline()) {
            return 0;
        }
        int inserted = 0;
        for (var bound : base.sources()) {
            var target = current.get(bound.document());
            Long pointer = firstPointer.getOrDefault(bound.document(), target == null ? null : target.version());
            if (pointer == null) {
                continue;
            }
            long revision = events.values().stream().filter(e -> e.eventPosition() > CUT
                    && e.targetVersionId() == pointer && e.kind().equals("APPLICABILITY"))
                    .mapToLong(e -> e.applicability() - 1).findFirst().orElse(applicability.getOrDefault(pointer, 0L));
            if (pointer != bound.version() || revision > bound.revision()) {
                var task = tasks.computeIfAbsent(base.id(), key -> new Task(base));
                var snapshot = new Source(bound.document(), pointer, revision);
                if (task.initial.putIfAbsent(bound.document(), snapshot) == null) {
                    task.history.add("MERGED");
                    inserted++;
                }
            }
        }
        return inserted;
    }

    private boolean eligible(Publication base, AnswerCardImpactWork.SourceEvent event) {
        var task = tasks.get(base.id());
        if (event.eventPosition() <= base.lower() || task == null && published.get(base.card()) != base.id()
                || task != null && task.completion != null && event.eventPosition() > task.completion.upper()) {
            return false;
        }
        return base.sources().stream().anyMatch(s -> s.document() == event.documentId()
                && (event.kind().equals("PUBLICATION") ? s.version() != event.targetVersionId()
                : s.version() == event.targetVersionId() && s.revision() < event.applicability()));
    }

    private List<AnswerCardImpactWork.Candidate> candidates(long position, long cursor, int limit) {
        return revisions.values().stream().filter(r -> r.id() > cursor && eligible(r, events.get(position)))
                .sorted(java.util.Comparator.comparingLong(Publication::id)).limit(limit)
                .map(r -> new AnswerCardImpactWork.Candidate(r.card(), r.id())).toList();
    }

    private int merge(AnswerCardImpactWork.Event event) {
        var base = revisions.get(event.baseRevisionId());
        var source = events.get(event.eventPosition());
        if (!eligible(base, source)) {
            return 0;
        }
        var task = tasks.computeIfAbsent(base.id(), key -> new Task(base));
        var target = new Source(source.documentId(), source.targetVersionId(), source.applicability());
        if (task.changes.putIfAbsent(event.eventPosition(), target) != null) {
            return 0;
        }
        task.history.add("MERGED");
        if (task.completion == null) {
            task.signal = Math.max(task.signal, event.eventPosition());
        }
        return 1;
    }
}
