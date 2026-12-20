package com.zhishiku.kb.app.service.impl.answercard;

import com.zhishiku.kb.app.auth.model.Permission;
import com.zhishiku.kb.app.auth.service.PermissionService;
import com.zhishiku.kb.app.domain.dto.answercard.AnswerCardImpactPageInput;
import com.zhishiku.kb.app.domain.dto.answercard.AnswerCardImpactRows;
import com.zhishiku.kb.app.domain.dto.answercard.AnswerCardDates;
import com.zhishiku.kb.app.domain.dto.answercard.AnswerCardSourceKey;
import com.zhishiku.kb.app.domain.vo.answercard.AnswerCardImpactViews;
import com.zhishiku.kb.app.domain.vo.answercard.AnswerCardViews;
import com.zhishiku.kb.app.mapper.answercard.AnswerCardImpactQueryMapper;
import com.zhishiku.kb.app.mapper.answercard.AnswerCardMapper;
import com.zhishiku.kb.app.query.QueryCursor;
import com.zhishiku.kb.app.query.QueryParameters;
import com.zhishiku.kb.app.service.answercard.AnswerCardFailure;
import com.zhishiku.kb.app.service.answercard.AnswerCardImpactReadService;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.function.ToLongFunction;

/** 对待办、明细和历史在同一只读快照中执行当前授权核对。 */
@Service
@Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ, timeout = 5)
public class AnswerCardImpactReadServiceImpl implements AnswerCardImpactReadService {
    private static final String MINE_CURSOR = "answer-card-impact-mine";
    private static final String DOCUMENT_CURSOR = "answer-card-impact-document";
    private static final String CHANGE_CURSOR = "answer-card-impact-changes";
    private static final String HISTORY_CURSOR = "answer-card-impact-history";
    private static final Set<String> STATES = Set.of("PENDING", "EDITING", "IN_REVIEW", "BLOCKED", "COMPLETED");
    private final AnswerCardImpactQueryMapper impacts;
    private final AnswerCardMapper cards;
    private final AnswerCardAccess access;

    public AnswerCardImpactReadServiceImpl(AnswerCardImpactQueryMapper impacts, AnswerCardMapper cards,
                                           AnswerCardAccess access) {
        this.impacts = impacts;
        this.cards = cards;
        this.access = access;
    }

    @Override
    public AnswerCardImpactViews.Page<AnswerCardImpactViews.Item> mine(long actor, AnswerCardImpactPageInput input) {
        var handle = access.current(actor);
        access.requireFunction(handle, Permission.ANSWER_CARD_WRITE);
        LocalDate today = AnswerCardReadServiceImpl.date(cards.now());
        var filters = QueryParameters.filters("actor", actor, "space", input.spaceId(), "status", input.status(),
                "limit", input.limit());
        Long after = after(input.cursor(), MINE_CURSOR, filters);
        String selectedStatus = status(input.status());
        var rows = impacts.mine(actor, input.spaceId(), selectedStatus, after, input.limit() + 1);
        return page(rows, input.limit(), after, MINE_CURSOR, filters, today, AnswerCardImpactRows.Task::taskId,
                row -> {
                    if (input.spaceId() != null && input.spaceId() != row.spaceId()
                            || selectedStatus == null && "COMPLETED".equals(row.status())) {
                        throw AnswerCardFailure.unavailable();
                    }
                    return item(row, handle, selectedStatus, null);
                });
    }

    @Override
    public AnswerCardImpactViews.DocumentPage documents(long actor, long documentId, long versionId,
                                                         AnswerCardImpactPageInput input) {
        var handle = access.current(actor);
        requireContentFunction(handle);
        access.requireSources(handle, List.of(new AnswerCardSourceKey(documentId, versionId, 0)), false);
        LocalDate today = AnswerCardReadServiceImpl.date(cards.now());
        var filters = QueryParameters.filters("actor", actor, "document", documentId, "version", versionId,
                "status", input.status(), "limit", input.limit());
        Long after = after(input.cursor(), DOCUMENT_CURSOR, filters);
        String selectedStatus = status(input.status());
        String coverage = impacts.documentCoverage(documentId, versionId);
        if (coverage == null || !Set.of("PENDING", "COMPLETE").contains(coverage)) {
            throw AnswerCardFailure.unavailable();
        }
        var counts = new String[]{"0", "0", "0", "0", "0"};
        var countRows = impacts.documentCounts(actor, documentId, versionId);
        if (countRows == null) {
            throw AnswerCardFailure.unavailable();
        }
        var counted = new HashSet<String>();
        for (var row : countRows) {
            int index = stateIndex(row.status());
            if (index < 0 || row.count() < 0 || !counted.add(row.status())) {
                throw AnswerCardFailure.unavailable();
            }
            counts[index] = Long.toString(row.count());
        }
        var rows = impacts.documents(actor, documentId, versionId, selectedStatus, after, input.limit() + 1);
        var page = page(rows, input.limit(), after, DOCUMENT_CURSOR, filters, today, AnswerCardImpactRows.Task::taskId,
                row -> item(row, handle, selectedStatus, documentId));
        long[] seen = new long[counts.length];
        for (var item : page.items()) {
            int index = stateIndex(item.status());
            if (++seen[index] > Long.parseLong(counts[index])) {
                throw AnswerCardFailure.unavailable();
            }
        }
        return new AnswerCardImpactViews.DocumentPage(Long.toString(documentId), Long.toString(versionId), coverage,
                new AnswerCardImpactViews.StatusCounts(counts[0], counts[1], counts[2], counts[3], counts[4]),
                page.items(), page.hasMore(), page.nextCursor(), page.asOfDate());
    }

    @Override
    public AnswerCardImpactViews.Task task(long actor, long taskId) {
        return task(access.current(actor), taskId);
    }

    private AnswerCardImpactViews.Task task(PermissionService.PrincipalHandle handle, long taskId) {
        requireContentFunction(handle);
        var row = impacts.task(handle.userId(), taskId);
        if (row == null) {
            throw AnswerCardFailure.hidden();
        }
        boolean completed = "COMPLETED".equals(row.status());
        if (row.taskId() != taskId || !STATES.contains(row.status()) || row.changeCount() < 1
                || (row.responsibleId() == null) != (row.responsibleName() == null)
                || (row.responsibleId() != null && row.responsibleId() <= 0)
                || completed != (row.completedRevisionId() != null) || completed != (row.completedAt() != null)
                || completed != (row.completedRoundNo() != null) || completed != (row.completedAvailability() != null)
                || completed && (row.responsibleId() == null || row.reviewSourceChanged()
                    || !Set.of("AVAILABLE", "SOURCE_CHANGED", "NOT_YET_EFFECTIVE", "EXPIRED", "HISTORICAL")
                        .contains(row.completedAvailability()))
                || "BLOCKED".equals(row.status()) != (row.blocker() != null)) {
            throw AnswerCardFailure.unavailable();
        }
        var sources = sources(handle, row, false);
        var responsible = row.responsibleId() == null ? null
                : new AnswerCardViews.Person(id(row.responsibleId()), row.responsibleName());
        return new AnswerCardImpactViews.Task(Long.toString(row.taskId()), Long.toString(row.cardId()),
                Long.toString(row.spaceId()), row.question(), status(row.status()), Long.toString(row.baseRevisionId()),
                row.createdAt(), row.initialized(), row.blocker(), id(row.completedRevisionId()), id(row.completedRoundNo()),
                row.completedAt(), row.reviewSourceChanged(), responsible, row.completedAvailability(), sources);
    }

    @Override
    public AnswerCardImpactViews.Page<AnswerCardImpactViews.Change> changes(long actor, long taskId,
                                                                            AnswerCardImpactPageInput input) {
        var handle = access.current(actor);
        var task = task(handle, taskId);
        LocalDate today = AnswerCardReadServiceImpl.date(cards.now());
        var filters = QueryParameters.filters("actor", actor, "task", taskId, "limit", input.limit());
        var cursor = QueryCursor.decode(input.cursor(), CHANGE_CURSOR);
        Long afterId = null;
        Long afterPosition = null;
        if (cursor != null) {
            cursor.verify(CHANGE_CURSOR, filters);
            afterId = cursor.id();
            afterPosition = cursor.position();
            if (afterPosition == null) {
                throw AnswerCardFailure.invalid();
            }
        }
        var rows = impacts.changes(actor, taskId, afterPosition, afterId, input.limit() + 1);
        if (rows == null || rows.size() > input.limit() + 1) {
            throw AnswerCardFailure.unavailable();
        }
        var changeIds = new HashSet<Long>();
        long previousPosition = afterPosition == null ? 0 : afterPosition;
        long previousId = afterId == null ? 0 : afterId;
        for (var row : rows) {
            if (row.changeId() <= 0 || !changeIds.add(row.changeId()) || row.cursorPosition() < previousPosition
                    || row.cursorPosition() == previousPosition && row.changeId() <= previousId
                    || row.initialized() != (row.cursorPosition() == 0)) {
                throw AnswerCardFailure.unavailable();
            }
            previousPosition = row.cursorPosition();
            previousId = row.changeId();
        }
        boolean hasMore = rows.size() > input.limit();
        var visible = rows.subList(0, Math.min(input.limit(), rows.size()));
        var targets = new HashSet<AnswerCardSourceKey>();
        for (var change : visible) {
            if (change.targetVersionId() == null || task.sources().stream().noneMatch(source ->
                    source.documentId().equals(Long.toString(change.documentId())))) {
                throw AnswerCardFailure.unavailable();
            }
            targets.add(new AnswerCardSourceKey(change.documentId(), change.targetVersionId(), 0));
        }
        var keys = List.copyOf(targets);
        for (int start = 0; start < keys.size(); start += 30) {
            verifySources(handle, keys.subList(start, Math.min(start + 30, keys.size())));
        }
        String next = null;
        if (hasMore) {
            var last = visible.getLast();
            next = QueryCursor.encode(CHANGE_CURSOR, filters, last.changeId(), last.cursorPosition());
        }
        return new AnswerCardImpactViews.Page<>(visible.stream().map(AnswerCardImpactReadServiceImpl::change).toList(),
                hasMore, next, today);
    }

    @Override
    public AnswerCardImpactViews.Page<AnswerCardImpactViews.History> history(long actor, long taskId,
                                                                            AnswerCardImpactPageInput input) {
        var handle = access.current(actor);
        task(handle, taskId);
        LocalDate today = AnswerCardReadServiceImpl.date(cards.now());
        var filters = QueryParameters.filters("actor", actor, "task", taskId, "limit", input.limit());
        Long after = after(input.cursor(), HISTORY_CURSOR, filters);
        var rows = impacts.history(actor, taskId, after, input.limit() + 1);
        return page(rows, input.limit(), after, HISTORY_CURSOR, filters, today, AnswerCardImpactRows.History::historyId,
                row -> {
                    if (row.revisionId() != null) {
                        var bound = cards.sources(row.revisionId());
                        if (bound == null || bound.size() > 10) {
                            throw AnswerCardFailure.unavailable();
                        }
                        verifySources(handle, AnswerCardWriteServiceImpl.keys(bound));
                    }
                    return history(row);
                });
    }

    @Override
    public AnswerCardImpactViews.Initialization initialization(long actor) {
        var handle = access.current(actor);
        access.requireFunction(handle, Permission.OPERATIONS_REPORTS_READ);
        var row = impacts.initialization();
        if (row == null || row.checkedCount() < 0 || row.unresolvedFailures() < 0
                || row.discoveryFailures() < 0 || row.discoveryFailures() > 1 || row.cardCheckFailures() < 0
                || row.summaryFailures() < 0 || row.summaryFailures() > 1
                || row.unresolvedFailures() - row.cardCheckFailures() != row.discoveryFailures() + row.summaryFailures()
                || ("DONE".equals(row.phase()) && row.unresolvedFailures() != 0)
                || row.ceiling() < 0 || row.cursorId() < 0 || row.cut() < 0 || row.progressedAt() == null
                || !Set.of("SCANNING", "SUMMARIZING", "DONE").contains(row.phase())) {
            throw AnswerCardFailure.unavailable();
        }
        return new AnswerCardImpactViews.Initialization(row.phase(), Long.toString(row.checkedCount()),
                Long.toString(row.unresolvedFailures()), new AnswerCardImpactViews.InitializationFailures(
                        Long.toString(row.discoveryFailures()), Long.toString(row.cardCheckFailures()),
                        Long.toString(row.summaryFailures())), row.progressedAt());
    }

    private AnswerCardImpactViews.Item item(AnswerCardImpactRows.Task row, PermissionService.PrincipalHandle handle,
                                            String expectedStatus, Long documentId) {
        if (row.changeCount() < 1 || row.firstImpactAt() == null || row.lastImpactAt() == null
                || !STATES.contains(row.status()) || (expectedStatus != null && !expectedStatus.equals(row.status()))) {
            throw AnswerCardFailure.unavailable();
        }
        var sources = sources(handle, row, documentId == null);
        var matched = types(row.matchedChangeTypes());
        if (documentId == null ? !matched.isEmpty() : matched.isEmpty() || sources.stream().noneMatch(s ->
                s.documentId().equals(documentId.toString()) && s.changeTypes().containsAll(matched))) {
            throw AnswerCardFailure.unavailable();
        }
        return new AnswerCardImpactViews.Item(Long.toString(row.taskId()), Long.toString(row.cardId()),
                Long.toString(row.spaceId()), row.question(), status(row.status()), Long.toString(row.baseRevisionId()),
                row.changeCount(), row.firstImpactAt(), row.lastImpactAt(), row.initialized(), matched, sources);
    }

    private List<AnswerCardImpactViews.Source> sources(PermissionService.PrincipalHandle handle,
                                                       AnswerCardImpactRows.Task task, boolean mine) {
        var rows = impacts.sources(handle.userId(), task.taskId());
        if (rows == null || rows.isEmpty() || rows.size() > 10) {
            throw AnswerCardFailure.unavailable();
        }
        var result = new ArrayList<AnswerCardImpactViews.Source>(rows.size());
        var documents = new HashSet<Long>();
        var keys = new LinkedHashMap<List<Long>, AnswerCardSourceKey>();
        for (var row : rows) {
            if (row.taskId() != task.taskId() || !documents.add(row.documentId())
                    || row.changeCount() < 0 || row.changeTypes() == null
                    || (row.changeCount() > 0 && (row.firstImpactAt() == null || row.lastImpactAt() == null
                        || row.changeTypes().isBlank()))
                    || (row.changeCount() == 0 && (row.firstImpactAt() != null || row.lastImpactAt() != null
                        || !row.changeTypes().isEmpty()))) {
                throw AnswerCardFailure.unavailable();
            }
            keys.put(List.of(row.documentId(), row.originalVersionId()),
                    new AnswerCardSourceKey(row.documentId(), row.originalVersionId(), row.originalApplicabilityVersion()));
            keys.put(List.of(row.documentId(), row.targetVersionId()),
                    new AnswerCardSourceKey(row.documentId(), row.targetVersionId(), row.targetApplicabilityVersion()));
            result.add(new AnswerCardImpactViews.Source(Long.toString(row.documentId()), row.title(),
                    Long.toString(row.originalVersionId()), Integer.toString(row.originalVersionNo()),
                    Long.toString(row.targetVersionId()), Integer.toString(row.targetVersionNo()),
                    Long.toString(row.originalApplicabilityVersion()), Long.toString(row.targetApplicabilityVersion()),
                    row.changeCount(), row.firstImpactAt(), row.lastImpactAt(), row.initialized(), types(row.changeTypes()),
                    declaration(row.originalFrom(), row.originalUntilKind(), row.originalUntil()),
                    declaration(row.targetFrom(), row.targetUntilKind(), row.targetUntil())));
        }
        if (rows.stream().mapToLong(AnswerCardImpactRows.Source::changeCount).sum() != task.changeCount()) {
            throw AnswerCardFailure.unavailable();
        }
        if (task.completedRevisionId() != null) {
            var resolved = cards.sources(task.completedRevisionId());
            if (resolved == null || resolved.isEmpty() || resolved.size() > 10) {
                throw AnswerCardFailure.unavailable();
            }
            for (var source : resolved) {
                keys.put(List.of(source.documentId(), source.versionId()),
                        new AnswerCardSourceKey(source.documentId(), source.versionId(), source.applicabilityVersion()));
            }
        }
        try {
            if (mine) {
                access.requireWriter(handle, task.spaceId());
            } else {
                access.requireContentOperator(handle, task.spaceId());
            }
        } catch (AnswerCardFailure mismatch) {
            throw AnswerCardFailure.unavailable();
        }
        verifySources(handle, List.copyOf(keys.values()));
        return List.copyOf(result);
    }

    private static AnswerCardImpactViews.Declaration declaration(LocalDate from, String kind, LocalDate until) {
        try {
            var dates = new AnswerCardDates(from, kind, until);
            return new AnswerCardImpactViews.Declaration(dates.effectiveFrom(), dates.untilKind(), dates.effectiveUntil());
        } catch (AnswerCardFailure invalid) {
            throw AnswerCardFailure.unavailable();
        }
    }

    private void verifySources(PermissionService.PrincipalHandle handle, List<AnswerCardSourceKey> keys) {
        try {
            access.requireSources(handle, keys, false);
        } catch (AnswerCardFailure mismatch) {
            throw AnswerCardFailure.unavailable();
        }
    }

    private static List<String> types(String raw) {
        if (raw == null) {
            throw AnswerCardFailure.unavailable();
        }
        List<String> types = raw.isEmpty() ? List.of() : List.of(raw.split(",", -1));
        if (types.stream().anyMatch(type -> !Set.of("PUBLICATION", "APPLICABILITY", "INITIALIZATION").contains(type))
                || new HashSet<>(types).size() != types.size()) {
            throw AnswerCardFailure.unavailable();
        }
        return types;
    }

    private static AnswerCardImpactViews.Change change(AnswerCardImpactRows.Change row) {
        return new AnswerCardImpactViews.Change(Long.toString(row.changeId()), Long.toString(row.documentId()),
                row.changeType(), row.eventAt(), row.recordedAt(), id(row.baseVersionId()), id(row.targetVersionId()),
                id(row.baseApplicabilityVersion()), id(row.targetApplicabilityVersion()), row.initialized());
    }

    private static AnswerCardImpactViews.History history(AnswerCardImpactRows.History row) {
        return new AnswerCardImpactViews.History(Long.toString(row.historyId()), row.type(), row.occurredAt(),
                row.recordedAt(), row.summary(), id(row.revisionId()), id(row.roundNo()));
    }

    private static <T, R> AnswerCardImpactViews.Page<R> page(List<T> rows, int limit, Long after, String kind,
            Map<String, Object> filters, LocalDate today, ToLongFunction<T> identity, Function<T, R> project) {
        if (rows == null || rows.size() > limit + 1) {
            throw AnswerCardFailure.unavailable();
        }
        Long previous = after;
        for (var row : rows) {
            long id = identity.applyAsLong(row);
            if (id <= 0 || previous != null && id >= previous) {
                throw AnswerCardFailure.unavailable();
            }
            previous = id;
        }
        boolean hasMore = rows.size() > limit;
        var visible = rows.subList(0, Math.min(limit, rows.size()));
        String cursor = hasMore ? QueryCursor.encode(kind, filters, identity.applyAsLong(visible.getLast())) : null;
        return new AnswerCardImpactViews.Page<>(visible.stream().map(project).toList(), hasMore, cursor, today);
    }

    private static Long after(String token, String kind, Map<String, Object> filters) {
        var cursor = QueryCursor.decode(token, kind);
        if (cursor == null) {
            return null;
        }
        cursor.verify(kind, filters);
        return cursor.id();
    }

    private static int stateIndex(String status) {
        return switch (status) {
            case "PENDING" -> 0;
            case "EDITING" -> 1;
            case "IN_REVIEW" -> 2;
            case "BLOCKED" -> 3;
            case "COMPLETED" -> 4;
            default -> -1;
        };
    }

    private static String status(String status) {
        if (status == null) {
            return null;
        }
        if (!STATES.contains(status)) {
            throw AnswerCardFailure.invalid();
        }
        return status;
    }

    private static String id(Long id) {
        return id == null ? null : Long.toString(id);
    }

    private static void requireContentFunction(PermissionService.PrincipalHandle handle) {
        if (!handle.functionalPermissions().contains(Permission.ANSWER_CARD_WRITE.code())
                && !handle.functionalPermissions().contains(Permission.ANSWER_CARD_REVIEW.code())) {
            throw AnswerCardFailure.forbidden();
        }
    }
}
