package com.zhishiku.kb.app.service.impl.health;

import com.zhishiku.kb.app.config.HealthScanProperties;
import com.zhishiku.kb.app.auth.service.PermissionService;
import com.zhishiku.kb.app.document.service.DocumentVersionAccessService;
import com.zhishiku.kb.app.domain.dto.health.HealthScanRows;
import com.zhishiku.kb.app.domain.vo.health.HealthScanStatusVo;
import com.zhishiku.kb.app.mapper.health.HealthScanMapper;
import com.zhishiku.kb.app.service.health.HealthFailure;
import com.zhishiku.kb.common.api.ApiException;
import com.zhishiku.kb.common.conversation.SourceKey;
import com.zhishiku.kb.common.review.VersionAccessPurpose;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Set;
import java.util.UUID;

/** 显式创建固定来源扫描；任务、权限筛选后的来源快照和幂等回执原子提交。 */
@Service
@RequiredArgsConstructor
public class HealthScanCommandService {
    private final HealthScanAccess access;
    private final HealthScanReadiness readiness;
    private final HealthScanMapper mapper;
    private final HealthScanProperties properties;
    private final DocumentVersionAccessService versions;
    private final PermissionService permissions;

    @Transactional(timeout = 8)
    public HealthScanStatusVo create(long spaceId, String token, String rawRequestId) {
        if (spaceId <= 0) {
            throw HealthFailure.invalid();
        }
        UUID requestId = HealthScanRequests.requestId(rawRequestId);
        var context = access.require(spaceId, token);
        var actor = permissions.principalOf(context.actorUserId());
        try {
            mapper.acquireAdmissionLock();
            var previous = mapper.byRequestId(requestId);
            if (previous != null) {
                if (previous.initiatorUserId() != context.actorUserId() || previous.spaceId() != spaceId) {
                    throw new HealthFailure(409, "REQUEST_ID_CONFLICT");
                }
                return view(previous, true);
            }
            if (mapper.activeBySpace(spaceId) != null) {
                throw new HealthFailure(409, "SCAN_ALREADY_ACTIVE");
            }
            if (mapper.countActiveScans() >= properties.maxActiveScans()) {
                throw HealthFailure.unavailable();
            }

            var plan = readiness.require(spaceId);
            var candidates = mapper.readableSources(spaceId, context.viewScope().visibleSpaceIdList(),
                    List.of(context.viewScope().principalKeys()), context.viewScope().clearanceLevel(),
                    plan.embeddingProfileId(), plan.embeddingFingerprint(), plan.embeddingEpoch(), plan.sourceLimit());
            if (candidates == null || candidates.size() > plan.sourceLimit()) {
                throw HealthFailure.unavailable();
            }
            Set<SourceKey> readable = candidates.isEmpty() ? Set.of()
                    : versions.visible(actor, Set.copyOf(candidates), VersionAccessPurpose.INTERACTIVE);
            List<SourceKey> sources = candidates.stream().filter(readable::contains).toList();
            if (sources.isEmpty()) {
                throw HealthFailure.unavailable();
            }

            UUID scanId = UUID.randomUUID();
            var input = new HealthScanRows.NewScan(scanId, requestId, context.actorUserId(), context.authEpoch(),
                    spaceId, plan.embeddingProfileId(), plan.embeddingEpoch(),
                    HealthScanAdmissionPolicy.fingerprint(plan), plan.minCosineSimilarity(), plan.sourceLimit(),
                    plan.chunkLimit(), plan.neighborsPerSource(), plan.candidateLimit(), plan.deadlineSeconds());
            if (mapper.insertScan(input) != 1 || mapper.insertSources(scanId, spaceId, sources) != sources.size()) {
                throw HealthFailure.unavailable();
            }
            var created = mapper.byId(scanId);
            if (created == null || !requestId.equals(created.requestId()) || !"QUEUED".equals(created.state())) {
                throw HealthFailure.unavailable();
            }
            return view(created, false);
        } catch (HealthFailure | ApiException expected) {
            throw expected;
        } catch (RuntimeException unavailable) {
            throw HealthFailure.unavailable();
        }
    }

    private static HealthScanStatusVo view(HealthScanRows.Task task, boolean replayed) {
        return new HealthScanStatusVo(task.scanId().toString(), Long.toString(task.spaceId()), task.state(),
                task.createdAt(), replayed);
    }
}
