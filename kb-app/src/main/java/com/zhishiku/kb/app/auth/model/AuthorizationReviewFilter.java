package com.zhishiku.kb.app.auth.model;

import java.util.List;

/**
 * 复核清单 SQL 的服务端过滤条件与当前资格快照。
 */
public record AuthorizationReviewFilter(
        String authorizationType,
        String status,
        long actorUserId,
        List<Long> manageableSpaceIds,
        boolean globalSpaceManager,
        boolean includeSpaceAcls,
        boolean includeDocumentAcls,
        boolean includeRoleBindings,
        List<String> managementPermissionCodes,
        Long afterGrantId,
        Integer afterSourceRank,
        int upcomingWindowDays,
        int fetch
) {
}
