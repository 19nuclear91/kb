package com.zhishiku.kb.app.auth.model;

import java.time.OffsetDateTime;

/**
 * 锁定后的单条授权源事实，仅供复核命令校验与更新使用。
 */
public record AuthorizationReviewGrant(
        String authorizationType,
        long grantId,
        long revision,
        Long spaceId,
        Long documentId,
        Long userId,
        Long roleId,
        Short principalTypeCode,
        Long principalId,
        String permission,
        OffsetDateTime expiresAt,
        OffsetDateTime reviewDueAt,
        OffsetDateTime lastReviewedAt,
        boolean active,
        String reviewStatus
) {
}
