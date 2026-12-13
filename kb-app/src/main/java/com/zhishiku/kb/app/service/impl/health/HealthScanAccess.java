package com.zhishiku.kb.app.service.impl.health;

import com.zhishiku.kb.app.auth.model.Permission;
import com.zhishiku.kb.app.auth.service.AdminQueryAccess;
import com.zhishiku.kb.app.auth.service.EpochSessionService;
import com.zhishiku.kb.app.auth.service.PermissionService.PrincipalHandle;
import com.zhishiku.kb.app.query.QueryException;
import com.zhishiku.kb.common.security.PermissionScope;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** 扫描发起同时要求当前雷达读取、独立扫描资格、空间管理和有效会话代次。 */
@Component
@RequiredArgsConstructor
public class HealthScanAccess {
    private final AdminQueryAccess admin;
    private final HealthAccess health;
    private final EpochSessionService sessions;

    public Context require(long spaceId, String token) {
        PrincipalHandle actor = admin.require(Permission.KNOWLEDGE_HEALTH_SCAN);
        PermissionScope scope = health.require(spaceId);
        var session = sessions.check(token);
        if (actor.userId() != session.userId() || scope.userId() != session.userId()) {
            throw QueryException.forbidden();
        }
        return new Context(actor.userId(), scope, session.authEpoch());
    }

    public record Context(
            long actorUserId,
            PermissionScope viewScope,
            long authEpoch
    ) {
    }
}
