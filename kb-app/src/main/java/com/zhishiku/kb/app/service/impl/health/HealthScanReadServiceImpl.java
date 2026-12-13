package com.zhishiku.kb.app.service.impl.health;

import com.zhishiku.kb.app.document.mapper.PublishedDocumentMapper;
import com.zhishiku.kb.app.document.model.PublishedDocumentReference;
import com.zhishiku.kb.app.document.service.DocumentVersionAccessService;
import com.zhishiku.kb.app.auth.service.PermissionService;
import com.zhishiku.kb.app.domain.dto.health.HealthScanRows;
import com.zhishiku.kb.app.domain.vo.health.HealthScanCandidatesVo;
import com.zhishiku.kb.app.domain.vo.health.HealthScanOverviewVo;
import com.zhishiku.kb.app.mapper.health.HealthScanMapper;
import com.zhishiku.kb.app.service.health.HealthFailure;
import com.zhishiku.kb.app.service.health.HealthScanReadService;
import com.zhishiku.kb.common.api.ApiException;
import com.zhishiku.kb.common.conversation.SourceKey;
import com.zhishiku.kb.common.review.VersionAccessPurpose;
import com.zhishiku.kb.common.security.PermissionScope;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** 读取最新空间扫描尝试及经查看者实时授权过滤的固定版本候选。 */
@Service
@RequiredArgsConstructor
public class HealthScanReadServiceImpl implements HealthScanReadService {
    private static final Set<String> STATES = Set.of("QUEUED", "RUNNING", "SUCCEEDED", "FAILED", "CANCELLED");

    private final HealthAccess access;
    private final HealthScanMapper scans;
    private final PermissionService permissions;
    private final DocumentVersionAccessService versions;
    private final PublishedDocumentMapper documents;

    @Override
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ, timeout = 6)
    public HealthScanOverviewVo overview(long spaceId) {
        try {
            if (spaceId <= 0) {
                throw HealthFailure.invalid();
            }
            access.requireContext(spaceId);
            var latest = scans.latestAttemptBySpace(spaceId);
            var current = scans.currentResultBySpace(spaceId);
            if (latest != null) {
                requireTask(latest, spaceId);
            }
            if (current != null) {
                requireTask(current, spaceId);
                if (!current.resultCurrent() || !"SUCCEEDED".equals(current.state()) || current.finishedAt() == null) {
                    throw HealthFailure.unavailable();
                }
            }
            var attempt = latest == null ? null : new HealthScanOverviewVo.Attempt(
                    latest.scanId().toString(), latest.state(), latest.createdAt(), latest.startedAt(), latest.finishedAt());
            var successful = current == null ? null : new HealthScanOverviewVo.SuccessfulScan(
                    current.scanId().toString(), current.finishedAt());
            return new HealthScanOverviewVo(Long.toString(spaceId), attempt, successful);
        } catch (HealthFailure | ApiException expected) {
            throw expected;
        } catch (RuntimeException unavailable) {
            throw HealthFailure.unavailable();
        }
    }

    @Override
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ, timeout = 8)
    public HealthScanCandidatesVo currentCandidates(long spaceId) {
        try {
            if (spaceId <= 0) {
                throw HealthFailure.invalid();
            }
            HealthAccess.Context context = access.requireContext(spaceId);
            HealthScanRows.Task current = scans.currentResultBySpace(spaceId);
            if (current == null) {
                return unavailableCandidates(spaceId);
            }
            requireTask(current, spaceId);
            if (!current.resultCurrent() || !"SUCCEEDED".equals(current.state()) || current.finishedAt() == null
                    || current.candidateLimit() < 1 || current.candidateLimit() > 10_000) {
                throw HealthFailure.unavailable();
            }

            List<HealthScanRows.CandidateRead> rows = scans.candidateRows(current.scanId(), spaceId,
                    current.candidateLimit() + 1);
            if (rows == null || rows.size() > current.candidateLimit()) {
                throw HealthFailure.unavailable();
            }
            int expectedOrder = 1;
            for (var row : rows) {
                requireCandidate(row, expectedOrder++, current);
            }
            List<SourceKey> sources = sources(rows);
            var actor = permissions.principalOf(context.actorUserId());
            Set<SourceKey> visible = sources.isEmpty() ? Set.of()
                    : versions.visible(actor, Set.copyOf(sources), VersionAccessPurpose.INTERACTIVE);
            Map<SourceKey, PublishedDocumentReference> titles = titles(sources, visible,
                    context.viewScope());
            var candidates = new ArrayList<HealthScanCandidatesVo.Candidate>();
            for (var row : rows) {
                SourceKey left = new SourceKey(row.leftDocumentId(), row.leftVersionId());
                SourceKey right = new SourceKey(row.rightDocumentId(), row.rightVersionId());
                if (!visible.contains(left) || !visible.contains(right)) {
                    continue;
                }
                PublishedDocumentReference leftTitle = titles.get(left);
                PublishedDocumentReference rightTitle = titles.get(right);
                if (leftTitle == null || rightTitle == null) {
                    continue;
                }
                candidates.add(new HealthScanCandidatesVo.Candidate(Long.toString(left.documentId()),
                        Long.toString(left.versionId()), leftTitle.title(), Long.toString(right.documentId()),
                        Long.toString(right.versionId()), rightTitle.title(), !row.leftCurrent() || !row.rightCurrent()));
            }
            return new HealthScanCandidatesVo(Long.toString(spaceId), current.scanId().toString(),
                    current.finishedAt(), true, List.copyOf(candidates));
        } catch (HealthFailure | ApiException expected) {
            throw expected;
        } catch (RuntimeException unavailable) {
            throw HealthFailure.unavailable();
        }
    }

    private Map<SourceKey, PublishedDocumentReference> titles(List<SourceKey> sources, Set<SourceKey> visible,
                                                               PermissionScope scope) {
        if (visible.isEmpty()) {
            return Map.of();
        }
        List<SourceKey> authorized = sources.stream().filter(visible::contains).distinct().toList();
        List<PublishedDocumentReference> rows = documents.visibleFixedSources(authorized,
                scope.visibleSpaceIdList(), List.of(scope.principalKeys()), scope.clearanceLevel());
        if (rows == null || rows.size() > authorized.size()) {
            throw HealthFailure.unavailable();
        }
        Map<SourceKey, PublishedDocumentReference> result = new HashMap<>();
        for (PublishedDocumentReference row : rows) {
            SourceKey key = new SourceKey(row.documentId(), row.versionId());
            if (!visible.contains(key) || !row.published() || row.title() == null || row.title().isBlank()
                    || result.putIfAbsent(key, row) != null) {
                throw HealthFailure.unavailable();
            }
        }
        return Map.copyOf(result);
    }

    private static List<SourceKey> sources(List<HealthScanRows.CandidateRead> rows) {
        Set<SourceKey> sources = new HashSet<>();
        for (var row : rows) {
            if (row == null || row.leftDocumentId() <= 0 || row.leftVersionId() <= 0
                    || row.rightDocumentId() <= 0 || row.rightVersionId() <= 0
                    || row.leftDocumentId() >= row.rightDocumentId()) {
                throw HealthFailure.unavailable();
            }
            sources.add(new SourceKey(row.leftDocumentId(), row.leftVersionId()));
            sources.add(new SourceKey(row.rightDocumentId(), row.rightVersionId()));
        }
        return List.copyOf(sources);
    }

    private static void requireCandidate(HealthScanRows.CandidateRead row, int expectedOrder,
                                         HealthScanRows.Task task) {
        if (row == null || row.sortOrder() != expectedOrder || row.leftDocumentId() >= row.rightDocumentId()
                || row.leftDocumentId() <= 0 || row.rightDocumentId() <= 0
                || row.leftVersionId() <= 0 || row.rightVersionId() <= 0
                || expectedOrder > task.candidateLimit()) {
            throw HealthFailure.unavailable();
        }
    }

    private static void requireTask(HealthScanRows.Task task, long spaceId) {
        if (task == null || task.scanId() == null || task.spaceId() != spaceId || !STATES.contains(task.state())
                || task.createdAt() == null || task.deadlineAt() == null
                || !task.deadlineAt().isAfter(task.createdAt())
                || "QUEUED".equals(task.state()) && (task.startedAt() != null || task.finishedAt() != null)
                || "RUNNING".equals(task.state()) && (task.startedAt() == null || task.finishedAt() != null)
                || !Set.of("QUEUED", "RUNNING").contains(task.state()) && task.finishedAt() == null
                || task.startedAt() != null && task.startedAt().isBefore(task.createdAt())
                || task.finishedAt() != null && task.finishedAt().isBefore(
                        task.startedAt() == null ? task.createdAt() : task.startedAt())
                || task.resultCurrent() && !"SUCCEEDED".equals(task.state())) {
            throw HealthFailure.unavailable();
        }
    }

    private static HealthScanCandidatesVo unavailableCandidates(long spaceId) {
        return new HealthScanCandidatesVo(Long.toString(spaceId), null, null, false, List.of());
    }
}
