package com.zhishiku.kb.app.service.impl.health;

import com.zhishiku.kb.app.domain.dto.health.HealthScanRows;
import com.zhishiku.kb.app.mapper.health.HealthScanMapper;
import com.zhishiku.kb.app.service.health.HealthFailure;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.UUID;

/** 扫描租约续期、失败和成功切换均使用独立短事务及 claim-token 栅栏。 */
@Service
@RequiredArgsConstructor
public class HealthScanExecutionTransactions {
    private final HealthScanMapper mapper;
    private final HealthScanExecutionAccess access;

    @Transactional(propagation = Propagation.REQUIRES_NEW, timeout = 3)
    public void renew(HealthScanRows.Task task, UUID owner, int leaseSeconds) {
        if (mapper.renewLease(task.scanId(), owner, task.claimToken(), leaseSeconds) != 1) {
            throw HealthFailure.unavailable();
        }
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW, timeout = 5)
    public void release(HealthScanRows.Task task, UUID owner) {
        mapper.releaseClaim(task.scanId(), owner, task.claimToken());
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW, timeout = 5)
    public void fail(HealthScanRows.Task task, UUID owner) {
        mapper.failClaim(task.scanId(), owner, task.claimToken());
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW, timeout = 8)
    public void succeed(HealthScanRows.Task task, UUID owner, List<HealthScanRows.Candidate> candidates) {
        if (candidates == null || candidates.size() > task.candidateLimit()) {
            throw HealthFailure.unavailable();
        }
        validateCandidates(candidates);
        access.requireCurrent(task);
        HealthScanRows.Task locked = mapper.lockById(task.scanId());
        if (!owns(locked, task, owner)) {
            throw HealthFailure.unavailable();
        }
        mapper.retireCurrentResult(task.spaceId());
        if (!candidates.isEmpty() && mapper.insertCandidates(task.scanId(), task.spaceId(), candidates) != candidates.size()) {
            throw HealthFailure.unavailable();
        }
        if (mapper.succeedClaim(task.scanId(), owner, task.claimToken()) != 1) {
            throw HealthFailure.unavailable();
        }
        mapper.deleteRetiredSources(task.spaceId(), task.scanId());
    }

    private static boolean owns(HealthScanRows.Task current, HealthScanRows.Task claimed, UUID owner) {
        return current != null && current.scanId().equals(claimed.scanId()) && "RUNNING".equals(current.state())
                && current.claimToken() == claimed.claimToken() && owner.equals(current.leaseOwner());
    }

    private static void validateCandidates(List<HealthScanRows.Candidate> candidates) {
        for (int index = 0; index < candidates.size(); index++) {
            var candidate = candidates.get(index);
            if (candidate == null || candidate.leftDocumentId() <= 0 || candidate.rightDocumentId() <= 0
                    || candidate.leftDocumentId() >= candidate.rightDocumentId() || candidate.leftVersionId() <= 0
                    || candidate.rightVersionId() <= 0 || candidate.sortOrder() != index + 1) {
                throw HealthFailure.unavailable();
            }
        }
    }
}
