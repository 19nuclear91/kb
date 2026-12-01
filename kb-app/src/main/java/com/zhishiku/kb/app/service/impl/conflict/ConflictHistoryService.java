package com.zhishiku.kb.app.service.impl.conflict;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.zhishiku.kb.app.auth.service.PermissionService;
import com.zhishiku.kb.app.domain.conflict.ConflictCheckEntity;
import com.zhishiku.kb.app.domain.conflict.ConflictPairEntity;
import com.zhishiku.kb.app.domain.conflict.ConflictSourceEntity;
import com.zhishiku.kb.app.domain.dto.conflict.ConflictReadableSource;
import com.zhishiku.kb.app.domain.req.conflict.ConflictRequests;
import com.zhishiku.kb.app.domain.vo.conflict.ConflictViews;
import com.zhishiku.kb.app.enums.conflict.ConflictCheckState;
import com.zhishiku.kb.app.enums.conflict.ConflictErrorCode;
import com.zhishiku.kb.app.enums.conflict.ConflictFreshness;
import com.zhishiku.kb.app.enums.conflict.ConflictPairState;
import com.zhishiku.kb.app.mapper.conflict.KnowledgeConflictMapper;
import com.zhishiku.kb.app.query.QueryCursor;
import com.zhishiku.kb.app.query.QueryParameters;
import com.zhishiku.kb.common.domain.dto.conflict.ConflictProtocol;
import com.zhishiku.kb.common.enums.conflict.ConflictSourceRole;
import com.zhishiku.kb.common.security.PermissionScope;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumMap;
import java.util.List;
import java.util.Objects;

/** 本人当前可读投影；参考撤权时整对与所有派生内容一并移除。 */
@Service
@RequiredArgsConstructor
public class ConflictHistoryService {
    private static final String CURSOR = "conflict-history";
    private final ConflictAccess access;
    private final PermissionService permissions;
    private final KnowledgeConflictMapper mapper;
    private final ConflictHistoryMaterial materials;
    private final ObjectMapper json;

    @Transactional(timeout = 10)
    public ConflictViews.CheckPage list(String token, ConflictRequests.PageQuery query) {
        var identity = access.currentIdentity(token);
        var scope = scope(identity);
        var filters = QueryParameters.filters("actor", identity.userId(), "epoch", identity.authEpoch(), "limit", query.limit());
        var cursor = QueryCursor.decode(query.cursor(), CURSOR);
        if (cursor != null) {
            cursor.verify(CURSOR, filters);
        }
        Long before = cursor == null ? null : cursor.id();
        var result = new ArrayList<ConflictViews.CheckSummary>();
        long stopAt = System.nanoTime() + java.util.concurrent.TimeUnit.SECONDS.toNanos(5);
        while (result.size() <= query.limit()) {
            if (System.nanoTime() > stopAt) {
                throw unavailable();
            }
            var page = mapper.visibleChecks(identity.userId(), Arrays.asList(scope.principalKeys()), scope.clearanceLevel(), before, query.limit() + 1);
            if (page == null) {
                throw unavailable();
            }
            for (var check : page) {
                before = check.getId();
                try {
                    result.add(project(check, scope, false).summary());
                } catch (ConflictAccessFailure hidden) {
                    if (hidden.errorCode() != ConflictErrorCode.FORBIDDEN_OR_NOT_FOUND) {
                        throw hidden;
                    }
                }
                if (result.size() > query.limit()) {
                    break;
                }
            }
            if (page.size() < query.limit() + 1) {
                break;
            }
        }
        boolean more = result.size() > query.limit();
        var items = result.stream().limit(query.limit()).toList();
        String next = more ? QueryCursor.encode(CURSOR, filters, Long.parseLong(items.getLast().checkId())) : null;
        return new ConflictViews.CheckPage(items, more, next);
    }

    @Transactional(timeout = 10)
    public ConflictViews.CheckDetail detail(String token, long checkId) {
        var identity = access.requireOwner(token, checkId);
        var check = mapper.lockById(checkId, identity.userId());
        return project(check, scope(identity), true);
    }

    private PermissionScope scope(ConflictAccess.CurrentIdentity identity) {
        var principal = permissions.principalOf(identity.userId());
        principal.requireEnabled();
        return permissions.resolve(principal, PermissionService.PERM_VIEW);
    }

    private ConflictViews.CheckDetail project(ConflictCheckEntity check, PermissionScope scope, boolean content) {
        if (check == null || check.getContentExpiresAt() != null && !check.getContentExpiresAt().isAfter(OffsetDateTime.now(ZoneOffset.UTC))) {
            throw hidden();
        }
        var sources = mapper.sources(check.getId());
        var main = sources.stream().filter(source -> source.getRole() == ConflictSourceRole.MAIN).findFirst().orElseThrow(ConflictHistoryService::unavailable);
        var mainView = visible(main, scope);
        if (mainView == null) {
            throw hidden();
        }
        var results = new ArrayList<ConflictViews.PairDetail>();
        ConflictProtocol.Source mainMaterial = null;
        boolean loadedMain = false;
        for (var pair : mapper.pairs(check.getId())) {
            var reference = sources.stream().filter(source -> source.getId().equals(pair.getReferenceSourceId())).findFirst()
                    .orElseThrow(ConflictHistoryService::unavailable);
            var view = visible(reference, scope);
            if (view == null) {
                continue;
            }
            boolean current = current(main, mainView) && current(reference, view);
            var freshness = current ? ConflictFreshness.CURRENT : ConflictFreshness.NEEDS_RECHECK;
            List<ConflictViews.FindingDetail> findings = List.of();
            if (content && pair.getStatus() == ConflictPairState.COMPLETED) {
                if (!loadedMain) {
                    mainMaterial = materials.read(main);
                    loadedMain = true;
                }
                var referenceMaterial = materials.read(reference);
                findings = mainMaterial == null || referenceMaterial == null ? null
                        : findings(pair, main, reference, mainMaterial, referenceMaterial);
                if (findings == null) {
                    freshness = ConflictFreshness.UNVERIFIABLE;
                    findings = List.of();
                }
            }
            var usage = mapper.lockUsage(pair.getUsageId());
            if (usage == null) {
                throw unavailable();
            }
            results.add(new ConflictViews.PairDetail(pair.getId().toString(), summary(reference, view), pair.getStatus(), freshness,
                    pair.getFailureCode(), new ConflictViews.UsageDetail(usage.getUsageStatus(), usage.getPromptTokens(), usage.getCompletionTokens(),
                    usage.getTotalTokens(), usage.getSettlementStatus()), findings,
                    content && mainView.editable() && freshness == ConflictFreshness.CURRENT && pair.getStatus() == ConflictPairState.COMPLETED));
        }
        var counts = counts(results);
        var summary = new ConflictViews.CheckSummary(check.getId().toString(), summary(main, mainView), visibleState(check, counts),
                check.getCreatedAt(), check.getFinishedAt(), check.getContentExpiresAt(), counts);
        return new ConflictViews.CheckDetail(summary, List.copyOf(results));
    }

    private List<ConflictViews.FindingDetail> findings(ConflictPairEntity pair, ConflictSourceEntity main, ConflictSourceEntity reference,
                                                       ConflictProtocol.Source mainMaterial, ConflictProtocol.Source referenceMaterial) {
        var result = new ArrayList<ConflictViews.FindingDetail>();
        var rows = mapper.findings(pair.getId());
        if (rows.size() > 32) {
            return null;
        }
        for (var finding : rows) {
            var citations = mapper.evidence(finding.getId());
            if (citations.size() < 2 || citations.size() > 16) {
                return null;
            }
            var evidence = new ArrayList<ConflictViews.EvidenceDetail>();
            for (var citation : citations) {
                boolean isMain = citation.getSide() == ConflictSourceRole.MAIN;
                var item = materials.evidence(citation, isMain ? main : reference, isMain ? mainMaterial : referenceMaterial);
                if (item == null) {
                    return null;
                }
                evidence.add(item);
            }
            if (evidence.stream().map(ConflictViews.EvidenceDetail::side).distinct().count() != 2) {
                return null;
            }
            var history = mapper.reviews(finding.getId()).stream().map(row -> new ConflictViews.ReviewDetail(row.getRevision().toString(),
                    row.getDecision(), row.getReason(), row.getCreatedAt())).toList();
            result.add(new ConflictViews.FindingDetail(finding.getId().toString(), finding.getType(), finding.getSubject(),
                    finding.getMainStatement(), finding.getReferenceStatement(), finding.getMainRawValue(), finding.getReferenceRawValue(),
                    finding.getMainUnit(), finding.getReferenceUnit(), finding.getMainComparator(), finding.getReferenceComparator(),
                    strings(finding.getConditionsJson()), finding.getReason(), strings(finding.getNeedsReviewJson()), evidence, history));
        }
        return List.copyOf(result);
    }

    private List<String> strings(String value) {
        try {
            return json.readValue(value, new TypeReference<List<String>>() { });
        } catch (Exception invalid) {
            throw unavailable();
        }
    }

    private ConflictReadableSource visible(ConflictSourceEntity source, PermissionScope scope) {
        return mapper.readableSource(source.getDocumentId(), source.getVersionId(), Arrays.asList(scope.principalKeys()), scope.clearanceLevel());
    }

    private static boolean current(ConflictSourceEntity source, ConflictReadableSource view) {
        return Objects.equals(source.getVersionId(), view.currentVersionId()) && source.getApplicabilityRevision() == view.applicabilityRevision();
    }

    private static ConflictViews.SourceSummary summary(ConflictSourceEntity source, ConflictReadableSource view) {
        return new ConflictViews.SourceSummary(source.getDocumentId().toString(), view.title(), view.spaceName(), source.getVersionId().toString(),
                view.versionNo(), Long.toString(source.getApplicabilityRevision()), source.getApplicabilityKind(), source.getEffectiveFrom(), source.getEffectiveUntil());
    }

    private static ConflictViews.PairCounts counts(List<ConflictViews.PairDetail> rows) {
        var counts = new EnumMap<ConflictPairState, Integer>(ConflictPairState.class);
        rows.forEach(row -> counts.merge(row.state(), 1, Integer::sum));
        return new ConflictViews.PairCounts(rows.size(), counts.getOrDefault(ConflictPairState.PENDING, 0), counts.getOrDefault(ConflictPairState.RUNNING, 0),
                counts.getOrDefault(ConflictPairState.COMPLETED, 0), counts.getOrDefault(ConflictPairState.UNAVAILABLE, 0), counts.getOrDefault(ConflictPairState.FAILED, 0),
                counts.getOrDefault(ConflictPairState.CANCELLED, 0));
    }

    private static ConflictCheckState visibleState(ConflictCheckEntity check, ConflictViews.PairCounts counts) {
        if (check.getStatus() == ConflictCheckState.CANCELLED) {
            return ConflictCheckState.CANCELLED;
        }
        if (counts.running() > 0) {
            return ConflictCheckState.RUNNING;
        }
        if (counts.pending() > 0) {
            return ConflictCheckState.PENDING;
        }
        return counts.total() > 0 && counts.completed() == counts.total() ? ConflictCheckState.COMPLETED : ConflictCheckState.INCOMPLETE;
    }

    private static ConflictAccessFailure hidden() {
        return new ConflictAccessFailure(ConflictErrorCode.FORBIDDEN_OR_NOT_FOUND, 404);
    }

    private static ConflictAccessFailure unavailable() {
        return new ConflictAccessFailure(ConflictErrorCode.DEPENDENCY_UNAVAILABLE, 503);
    }
}
