package com.zhishiku.kb.app.service.impl.answercard;

import com.zhishiku.kb.app.auth.mapper.PermissionMapper;
import com.zhishiku.kb.app.auth.mapper.RolePermissionMapper;
import com.zhishiku.kb.app.auth.service.PermissionService;
import com.zhishiku.kb.app.domain.answercard.AnswerCardSource;
import com.zhishiku.kb.app.domain.dto.answercard.AnswerCardImpactPageInput;
import com.zhishiku.kb.app.domain.dto.answercard.AnswerCardImpactRows;
import com.zhishiku.kb.app.domain.dto.answercard.AnswerCardSourceFact;
import com.zhishiku.kb.app.domain.dto.answercard.AnswerCardSourceKey;
import com.zhishiku.kb.app.mapper.answercard.AnswerCardImpactQueryMapper;
import com.zhishiku.kb.app.mapper.answercard.AnswerCardSourceMapper;
import com.zhishiku.kb.app.query.QueryException;
import com.zhishiku.kb.app.service.answercard.AnswerCardFailure;
import com.zhishiku.kb.app.service.impl.answercard.ImpactMemory.Source;
import com.zhishiku.kb.app.service.impl.answercard.ImpactMemory.Task;
import com.zhishiku.kb.app.space.service.SpaceQueryService;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mybatis.spring.SqlSessionTemplate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyShort;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.nullable;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class AnswerCardImpactVisibilityTest {
    private static final Source V1 = new Source(1, 11, 0);
    private static final Source V2 = new Source(1, 12, 0);
    private static final Source V3 = new Source(1, 13, 0);
    private static final Source SECRET = new Source(2, 21, 0);
    private static final AnswerCardImpactPageInput ALL = new AnswerCardImpactPageInput(null, null, 20, null);
    private final ImpactMemory memory = new ImpactMemory();
    private final PermissionMapper identities = mock(PermissionMapper.class);
    private final RolePermissionMapper roles = mock(RolePermissionMapper.class);
    private final AnswerCardSourceMapper sources = mock(AnswerCardSourceMapper.class);
    private final AnswerCardImpactQueryMapper queries = mock(AnswerCardImpactQueryMapper.class);
    private final AnswerCardAccess access = new AnswerCardAccess(new PermissionService(identities, null, roles),
            mock(SpaceQueryService.class), sources, mock(SqlSessionTemplate.class));
    private final AnswerCardImpactReadServiceImpl service = new AnswerCardImpactReadServiceImpl(queries, memory.cards, access);
    private final Set<Long> evidence = new HashSet<>(Set.of(11L, 12L, 13L, 14L, 21L));
    private final Set<Long> exceptions = new HashSet<>();
    private final Set<String> space = new HashSet<>(Set.of("view", "edit", "review"));
    private short clearance = 2;

    @BeforeEach
    void configure() {
        when(memory.cards.now()).thenReturn(memory.now);
        when(identities.findClearanceLevel(anyLong())).thenAnswer(call -> clearance);
        when(identities.findRoleIds(anyLong())).thenReturn(List.of());
        when(identities.findDeptChainIds(anyLong())).thenReturn(List.of());
        when(identities.findVisibleSpaceIds(anyList(), anyString())).thenAnswer(call ->
                space.contains(call.<String>getArgument(1)) ? List.of(9L) : List.of());
        when(roles.findUserPermissions(anyLong())).thenReturn(List.of("answer:card:write"));
        when(roles.findUserPermissions(8)).thenReturn(List.of("answer:card:review"));
        when(roles.findUserPermissions(10)).thenReturn(List.of("space:manage-all"));
        when(roles.findUserPermissions(11)).thenReturn(List.of("document:publish"));
        when(sources.facts(anyList(), anyList(), anyList(), anyShort())).thenAnswer(call -> {
            List<AnswerCardSourceKey> keys = call.getArgument(0);
            List<Long> spaces = call.getArgument(1);
            short level = call.getArgument(3);
            return keys.stream().filter(key -> evidence.contains(key.versionId()) && (key.documentId() == 1
                    ? spaces.contains(9L) : level >= 2 && exceptions.contains(key.documentId())))
                    .map(key -> new AnswerCardSourceFact(key.documentId(), key.versionId(), 9, "制度", 1,
                            key.versionId(), key.applicabilityVersion(), null, "UNDECLARED", null)).toList();
        });
        when(memory.cards.sources(anyLong())).thenAnswer(call -> {
            long id = call.getArgument(0);
            return memory.revisions.get(id).sources().stream().map(s -> new AnswerCardSource(id, s.document(),
                    s.version(), s.revision(), null, "UNDECLARED", null)).toList();
        });
        when(queries.task(anyLong(), anyLong())).thenAnswer(call -> visible(call.getArgument(0)).stream()
                .filter(t -> t.id == call.<Long>getArgument(1)).map(t -> row(t, null)).findFirst().orElse(null));
        when(queries.sources(anyLong(), anyLong())).thenAnswer(call -> {
            var task = memory.tasks.values().stream().filter(t -> t.id == call.<Long>getArgument(1)).findFirst().orElseThrow();
            return task.base.sources().stream().map(s -> source(task, s)).toList();
        });
        when(queries.mine(anyLong(), nullable(Long.class), nullable(String.class), nullable(Long.class), anyInt()))
                .thenAnswer(call -> {
                    long actor = call.getArgument(0);
                    Long selected = call.getArgument(1);
                    String status = call.getArgument(2);
                    Long after = call.getArgument(3);
                    return visible(actor).stream().filter(t -> t.owner() == actor && (selected == null || selected == 9)
                            && (status == null ? t.completion == null : status.equals(t.status()))
                            && (after == null || t.id < after)).limit(call.<Integer>getArgument(4)).map(t -> row(t, null)).toList();
                });
        when(queries.documentCoverage(anyLong(), anyLong())).thenReturn("COMPLETE");
        when(queries.documents(anyLong(), anyLong(), anyLong(), nullable(String.class), nullable(Long.class), anyInt()))
                .thenAnswer(call -> {
                    String status = call.getArgument(3);
                    Long after = call.getArgument(4);
                    return matching(call.getArgument(0), call.getArgument(1), call.getArgument(2)).stream()
                            .filter(t -> (status == null || status.equals(t.status())) && (after == null || t.id < after))
                            .limit(call.<Integer>getArgument(5)).map(t -> row(t, call.getArgument(2))).toList();
                });
        when(queries.documentCounts(anyLong(), anyLong(), anyLong())).thenAnswer(call ->
                matching(call.getArgument(0), call.getArgument(1), call.getArgument(2)).stream()
                        .collect(Collectors.groupingBy(Task::status, Collectors.counting())).entrySet().stream()
                        .map(e -> new AnswerCardImpactRows.Count(e.getKey(), e.getValue())).toList());
        memory.publish(1, 101, 10, V1);
        memory.publish(2, 102, 10, V1, SECRET);
        memory.event(20, V2, "PUBLICATION");
        memory.event(25, V3, "PUBLICATION");
        memory.analyze(25);
        memory.analyze(20);
    }

    @Test
    void reverseLookupAndCountUseOneVisibleTaskPerVersionAndNeverExposeHiddenPagination() {
        var single = new AnswerCardImpactPageInput(null, "PENDING", 1, null);
        var intermediate = service.documents(8, 1, 12, single);
        assertThat(intermediate.items()).hasSize(1);
        assertThat(intermediate.items().getFirst().matchedChangeTypes()).containsExactly("PUBLICATION");
        assertThat(intermediate.items().getFirst().sources().getFirst().targetVersionId()).isEqualTo("13");
        assertThat(intermediate.statusCounts().pending()).isEqualTo("1");
        assertThat(intermediate.hasMore()).isFalse();
        assertThat(service.documents(8, 1, 11, ALL).items()).isEmpty();
        assertThat(service.documents(8, 1, 13, ALL).items()).hasSize(1);
        for (long position : List.of(26L, 27L)) {
            memory.event(position, new Source(1, 11, position - 25), "APPLICABILITY");
            memory.analyze(position);
        }
        var same = service.documents(8, 1, 11, ALL);
        assertThat(same.statusCounts().pending()).isEqualTo("1");
        assertThat(same.items()).hasSize(1);
        assertThat(same.items().getFirst().matchedChangeTypes()).containsExactly("APPLICABILITY");
        assertThat(same.items().getFirst().changeCount()).isEqualTo(4);
        exceptions.add(2L);
        var page = service.documents(8, 1, 12, single);
        assertThat(page.hasMore()).isTrue();
        assertThat(page.statusCounts().pending()).isEqualTo("2");
        exceptions.clear();
        var next = service.documents(8, 1, 12, new AnswerCardImpactPageInput(null, "PENDING", 1, page.nextCursor()));
        assertThat(next.items()).extracting(i -> i.taskId()).containsExactly("1");
        assertThat(next.statusCounts().pending()).isEqualTo("1");
    }

    @Test
    void documentCursorCannotCrossVersionsOwnersStatusesOrPageSizes() {
        exceptions.add(2L);
        var first = service.documents(8, 1, 12, new AnswerCardImpactPageInput(null, "PENDING", 1, null));
        assertThat(first.hasMore()).isTrue();
        var next = new AnswerCardImpactPageInput(null, "PENDING", 1, first.nextCursor());
        for (Runnable request : List.<Runnable>of(
                () -> service.documents(8, 1, 13, next),
                () -> service.documents(9, 1, 12, next),
                () -> service.documents(8, 1, 12, new AnswerCardImpactPageInput(null, "BLOCKED", 1, first.nextCursor())),
                () -> service.documents(8, 1, 12, new AnswerCardImpactPageInput(null, "PENDING", 20, first.nextCursor())))) {
            assertThatThrownBy(request::run).isInstanceOfSatisfying(QueryException.class,
                    error -> assertThat(error.status()).isEqualTo(400));
        }
    }

    @Test
    void repeatedHistoryOrChangeBoundaryFailsWithoutReturningAPartialPage() {
        var entry = new AnswerCardImpactRows.History(10, "MERGED", memory.now, memory.now, "合并", null, null);
        var change = new AnswerCardImpactRows.Change(12, 20, 1, "PUBLICATION", memory.now, memory.now,
                11L, 12L, 0L, 0L, false);
        when(queries.history(8, 1, null, 2)).thenReturn(List.of(entry, entry));
        when(queries.changes(8, 1, null, null, 2)).thenReturn(List.of(change, change));
        var input = new AnswerCardImpactPageInput(null, null, 1, null);
        denied(503, () -> service.history(8, 1, input));
        denied(503, () -> service.changes(8, 1, input));
    }

    @Test
    void spaceManagersPublishersAndUnqualifiedReadersCannotUseAnotherOperatorsAccess() {
        denied(403, () -> service.task(10, 1));
        denied(403, () -> service.task(11, 1));
        denied(403, () -> service.mine(8, ALL));
        denied(404, () -> service.task(8, 2));
        denied(404, () -> service.task(8, 999));
        exceptions.add(2L);
        assertThat(service.task(8, 2).sources()).hasSize(2);
        assertThat(service.task(9, 2).sources()).hasSize(2);
        assertThat(service.mine(9, ALL).items()).isEmpty();
        clearance = 1;
        denied(404, () -> service.task(8, 2));
        clearance = 2;
        space.remove("review");
        denied(404, () -> service.task(8, 2));
        space.remove("edit");
        denied(404, () -> service.task(9, 2));
        space.add("edit");
        space.remove("view");
        denied(404, () -> service.task(9, 2));
        space.add("view");
        evidence.remove(21L);
        denied(404, () -> service.task(9, 2));
        evidence.remove(12L);
        denied(404, () -> service.documents(9, 1, 12, ALL));
        when(roles.findUserPermissions(9)).thenReturn(List.of());
        denied(403, () -> service.task(9, 1));
    }

    @Test
    void allFiveStatusesFollowCurrentTenureOrTheOwnerAtEachIndependentClosure() {
        assertThat(service.mine(7, ALL).items()).hasSize(1);
        assertThat(mine(7, "PENDING")).isEqualTo(1);
        assertThat(service.mine(7, new AnswerCardImpactPageInput(12L, null, 20, null)).items()).isEmpty();
        memory.save(101, 25, V3);
        assertThat(mine(7, "EDITING")).isEqualTo(1);
        memory.actions.add(new ImpactMemory.Action(101, 25, "IN_REVIEW", 1));
        assertThat(mine(7, "IN_REVIEW")).isEqualTo(1);
        memory.tasks.get(101L).blocker = "NO_SOURCE";
        assertThat(mine(7, "BLOCKED")).isEqualTo(1);
        memory.assign(1, 9, 25);
        assertThat(service.mine(7, ALL).items()).isEmpty();
        assertThat(service.mine(9, ALL).items()).hasSize(1);
        memory.approve(101, 103, 1, 25, V3);
        memory.event(30, new Source(1, 14, 0), "PUBLICATION");
        memory.analyze(30);
        memory.assign(1, 7, 30);
        memory.approve(103, 104, 2, 30, memory.current.get(1L));
        assertThat(service.mine(7, ALL).items()).isEmpty();
        assertThat(mine(9, "COMPLETED")).isEqualTo(1);
        assertThat(mine(7, "COMPLETED")).isEqualTo(1);
        var firstClosure = service.task(8, 1);
        assertThat(firstClosure.sources().getFirst().targetVersionId()).isEqualTo("13");
        assertThat(firstClosure.responsible().userId()).isEqualTo("9");
        assertThat(firstClosure.completedAvailability()).isEqualTo("HISTORICAL");
        assertThat(service.documents(8, 1, 12, ALL).statusCounts().completed()).isEqualTo("1");
    }

    @Test
    void closureOfRemovedSourceAndDraftHistoryHaveSeparateCurrentAccessChecks() {
        memory.save(101, 25, SECRET);
        memory.current.put(2L, SECRET);
        var hiddenDraft = new AnswerCardImpactRows.History(4, "REJECTED", memory.now, memory.now, "驳回", 200L, 2L);
        var late = new AnswerCardImpactRows.History(5, "MERGED", memory.now.minusDays(3), memory.now, "合并", null, null);
        var created = new AnswerCardImpactRows.History(1, "CREATED", memory.now.minusDays(1), memory.now.minusDays(1), "创建", null, null);
        when(queries.history(eq(8L), eq(1L), nullable(Long.class), eq(2))).thenAnswer(call -> {
            Long before = call.getArgument(2);
            return List.of(late, hiddenDraft, created).stream().filter(h -> h.revisionId() == null || exceptions.contains(2L))
                    .filter(h -> before == null || h.historyId() < before).limit(2).toList();
        });
        var first = service.history(8, 1, new AnswerCardImpactPageInput(null, null, 1, null));
        assertThat(first.items().getFirst().historyId()).isEqualTo("5");
        var next = service.history(8, 1, new AnswerCardImpactPageInput(null, null, 1, first.nextCursor()));
        assertThat(next.items()).extracting(h -> h.historyId()).containsExactly("1");
        assertThat(next.hasMore()).isFalse();
        assertThat(service.task(8, 1).sources()).hasSize(1);
        memory.approve(101, 103, 3, 25, SECRET);
        denied(404, () -> service.task(8, 1));
        exceptions.add(2L);
        assertThat(service.task(8, 1).sources().getFirst().targetVersionId()).isEqualTo("13");
        evidence.remove(11L);
        denied(404, () -> service.task(8, 1));
        denied(404, () -> service.history(8, 1, ALL));
        assertThat(service.documents(8, 1, 12, ALL).statusCounts().completed()).isEqualTo("0");
        assertThat(memory.tasks.get(101L).completion.round()).isEqualTo(3);
    }

    @Test
    void changeContinuationUsesOccurrencePositionAndIdentityEvenWhenRegistrationOrderDiffers() {
        var initial = new AnswerCardImpactRows.Change(42, 0, 1, "INITIALIZATION", memory.now, memory.now,
                11L, 12L, 0L, 0L, true);
        var earlier = new AnswerCardImpactRows.Change(98, 20, 1, "PUBLICATION", ImpactMemory.TIME, memory.now,
                11L, 12L, 0L, 0L, false);
        var later = new AnswerCardImpactRows.Change(61, 25, 1, "PUBLICATION", ImpactMemory.TIME, memory.now,
                11L, 13L, 0L, 0L, false);
        when(queries.changes(8, 1, null, null, 2)).thenReturn(List.of(initial, earlier));
        when(queries.changes(8, 1, 0L, 42L, 2)).thenReturn(List.of(earlier, later));
        when(queries.changes(8, 1, 20L, 98L, 2)).thenReturn(List.of(later));
        String cursor = null;
        for (String expected : List.of("42", "98", "61")) {
            var page = service.changes(8, 1, new AnswerCardImpactPageInput(null, null, 1, cursor));
            assertThat(page.items()).extracting(c -> c.changeId()).containsExactly(expected);
            cursor = page.nextCursor();
        }
        assertThat(cursor).isNull();
        evidence.remove(12L);
        denied(503, () -> service.changes(8, 1, new AnswerCardImpactPageInput(null, null, 1, null)));
    }

    private List<Task> visible(long actor) {
        var handle = access.current(actor);
        return memory.tasks.values().stream().filter(t -> {
            try {
                access.requireContentOperator(handle, 9);
                check(actor, t.base.sources());
                if (t.completion != null) {
                    check(actor, memory.revisions.get(t.completion.revision()).sources());
                    check(actor, List.copyOf(t.closure.values()));
                }
                return true;
            } catch (AnswerCardFailure failure) {
                if (failure.status() != 404) {
                    throw failure;
                }
                return false;
            }
        }).sorted(Comparator.comparingLong((Task t) -> t.id).reversed()).toList();
    }

    private void check(long actor, List<Source> bound) {
        access.requireSources(access.current(actor), bound.stream().map(s -> new AnswerCardSourceKey(s.document(),
                s.version(), s.revision())).toList(), false);
    }

    private List<Task> matching(long actor, long doc, long version) {
        return visible(actor).stream().filter(t -> t.changes.values().stream()
                .anyMatch(s -> s.document() == doc && s.version() == version)).toList();
    }

    private AnswerCardImpactRows.Task row(Task t, Long version) {
        String types = t.changes.entrySet().stream().filter(e -> version != null && e.getValue().version() == version)
                .map(e -> memory.events.get(e.getKey()).kind()).distinct().collect(Collectors.joining(","));
        return new AnswerCardImpactRows.Task(t.id, t.base.card(), 9, "问题", t.status(), t.base.id(), t.changes.size(),
                ImpactMemory.TIME, ImpactMemory.TIME, false, t.created, t.blocker, t.completion == null ? null : t.completion.revision(),
                t.completion == null ? null : t.completion.round(), t.completion == null ? null : memory.now,
                t.reviewSourceChanged(), t.owner(), "责任人" + t.owner(), t.completion == null ? null :
                    memory.published.get(t.base.card()) == t.completion.revision() ? "AVAILABLE" : "HISTORICAL", types);
    }

    private AnswerCardImpactRows.Source source(Task task, Source source) {
        var target = (task.completion == null ? memory.current : task.closure).get(source.document());
        var events = task.changes.entrySet().stream().filter(e -> e.getValue().document() == source.document())
                .map(e -> memory.events.get(e.getKey()).kind()).toList();
        return new AnswerCardImpactRows.Source(task.id, source.document(), "依据", source.version(), 1, target.version(),
                3, source.revision(), target.revision(), events.size(), events.isEmpty() ? null : ImpactMemory.TIME,
                events.isEmpty() ? null : ImpactMemory.TIME, false, events.stream().distinct().collect(Collectors.joining(",")),
                null, "UNDECLARED", null, null, "UNDECLARED", null);
    }

    private int mine(long actor, String status) {
        return service.mine(actor, new AnswerCardImpactPageInput(9L, status, 20, null)).items().size();
    }

    private static void denied(int status, Runnable action) {
        assertThatThrownBy(action::run).isInstanceOfSatisfying(AnswerCardFailure.class,
                failure -> assertThat(failure.status()).isEqualTo(status));
    }
}
