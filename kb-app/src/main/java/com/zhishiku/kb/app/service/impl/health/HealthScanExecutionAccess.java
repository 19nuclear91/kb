package com.zhishiku.kb.app.service.impl.health;

import com.zhishiku.kb.app.auth.model.Permission;
import com.zhishiku.kb.app.auth.service.EpochSessionService;
import com.zhishiku.kb.app.auth.service.PermissionService;
import com.zhishiku.kb.app.document.service.DocumentVersionAccessService;
import com.zhishiku.kb.app.domain.dto.health.HealthScanRows;
import com.zhishiku.kb.app.embedding.service.EmbeddingControlService;
import com.zhishiku.kb.app.knowledgegap.mapper.KnowledgeGapTopicMapper;
import com.zhishiku.kb.app.mapper.health.HealthScanMapper;
import com.zhishiku.kb.app.query.QueryException;
import com.zhishiku.kb.app.service.health.HealthFailure;
import com.zhishiku.kb.app.space.service.SpaceQueryService;
import com.zhishiku.kb.common.conversation.SourceKey;
import com.zhishiku.kb.common.embedding.EmbeddingClientRegistry;
import com.zhishiku.kb.common.review.VersionAccessPurpose;
import com.zhishiku.kb.common.security.PermissionScope;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Set;

/** 后台每批重核发起人的身份代次、扫描资格、空间管理、固定来源、profile 与索引代次。 */
@Service
@RequiredArgsConstructor
public class HealthScanExecutionAccess {
    private final EpochSessionService sessions;
    private final PermissionService permissions;
    private final SpaceQueryService spaces;
    private final EmbeddingControlService embedding;
    private final EmbeddingClientRegistry clients;
    private final HealthScanMapper scans;
    private final DocumentVersionAccessService versions;

    @Transactional(readOnly = true, timeout = 6)
    public PermissionScope requireCurrent(HealthScanRows.Task task) {
        try {
            if (!sessions.executionIdentityCurrent(task.initiatorUserId(), task.initiatorAuthEpoch())) {
                throw HealthFailure.unavailable();
            }
            var actor = permissions.principalOf(task.initiatorUserId());
            actor.requireEnabled();
            var functional = actor.functionalPermissions();
            if (!functional.contains(Permission.KNOWLEDGE_HEALTH_READ.code())
                    || !functional.contains(Permission.KNOWLEDGE_HEALTH_SCAN.code())) {
                throw HealthFailure.unavailable();
            }
            var managedSpace = spaces.findManaged(actor, task.spaceId());
            if (managedSpace == null || !Boolean.FALSE.equals(managedSpace.getArchived())) {
                throw HealthFailure.unavailable();
            }

            var control = embedding.lockShared();
            if (!control.active() || control.epoch() != task.embeddingEpoch()
                    || !task.embeddingProfileId().equals(control.activeProfileId())) {
                throw HealthFailure.unavailable();
            }
            var client = clients.find(control.activeProfileId(), control.activeFingerprint()).orElse(null);
            if (client == null || isLocal(client.profile())
                    || !client.profile().fingerprint().equals(control.activeFingerprint())) {
                throw HealthFailure.unavailable();
            }
            if (!HealthScanAdmissionPolicy.fingerprint(task, control.activeFingerprint())
                    .equals(task.configFingerprint())) {
                throw HealthFailure.unavailable();
            }

            PermissionScope view = permissions.resolve(actor, PermissionService.PERM_VIEW);
            if (view.userId() != task.initiatorUserId() || view.clearanceLevel() < 0) {
                throw HealthFailure.unavailable();
            }
            List<SourceKey> frozen = scans.sources(task.scanId());
            if (frozen == null || frozen.isEmpty() || frozen.size() > task.sourceLimit()) {
                throw HealthFailure.unavailable();
            }
            List<SourceKey> current = scans.currentReadableSources(task.scanId(), task.spaceId(),
                    view.visibleSpaceIdList(), List.of(view.principalKeys()), view.clearanceLevel(),
                    task.embeddingProfileId(), control.activeFingerprint(), task.embeddingEpoch());
            if (current == null || !Set.copyOf(frozen).equals(Set.copyOf(current))) {
                throw HealthFailure.unavailable();
            }
            if (!versions.visible(actor, Set.copyOf(frozen), VersionAccessPurpose.INTERACTIVE).equals(Set.copyOf(frozen))) {
                throw HealthFailure.unavailable();
            }
            return view;
        } catch (HealthFailure | QueryException expected) {
            throw expected;
        } catch (RuntimeException unavailable) {
            throw HealthFailure.unavailable();
        }
    }

    private static boolean isLocal(com.zhishiku.kb.common.embedding.EmbeddingProfile profile) {
        return "local".equals(profile.profileId()) || "local".equals(profile.provider())
                || "local".equals(profile.modelSource()) || "local-hash-v1".equals(profile.model());
    }
}
