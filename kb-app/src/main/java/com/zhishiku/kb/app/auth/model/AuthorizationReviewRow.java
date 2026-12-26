package com.zhishiku.kb.app.auth.model;

import java.time.OffsetDateTime;

/**
 * 复核查询 Mapper 的内部游标行；sourceRank 只用于稳定合并，不向 API 返回。
 */
public record AuthorizationReviewRow(
        int sourceRank,
        String authorizationType,
        long grantId,
        long revision,
        Long spaceId,
        Long documentId,
        Long userId,
        Long roleId,
        String principalType,
        Long principalId,
        String permission,
        OffsetDateTime expiresAt,
        OffsetDateTime reviewDueAt,
        OffsetDateTime lastReviewedAt,
        String authorizationStatus,
        String reviewStatus
) {
    public AuthorizationReviewItem toItem() {
        return new AuthorizationReviewItem(authorizationType, grantId, revision, spaceId, documentId,
                userId, roleId, principalType, principalId, permission, expiresAt, reviewDueAt,
                lastReviewedAt, authorizationStatus, reviewStatus);
    }
}
