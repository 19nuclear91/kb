package com.zhishiku.kb.app.auth.model;

import io.swagger.v3.oas.annotations.media.Schema;

import java.time.OffsetDateTime;

/**
 * 授权复核决定的固定回执摘要。
 */
@Schema(name = "AuthorizationReviewCommandResult", description = "授权复核决定及更新后的最小授权摘要")
public record AuthorizationReviewCommandResult(
        @Schema(description = "授权类别：SPACE_ACL、DOCUMENT_ACL 或 USER_ROLE",
                allowableValues = {"SPACE_ACL", "DOCUMENT_ACL", "USER_ROLE"})
        String authorizationType,
        @Schema(description = "稳定授权来源 ID")
        long grantId,
        @Schema(description = "固定动作：CONFIRMED、REVOKED 或 REVIEW_CYCLE_CHANGED",
                allowableValues = {"CONFIRMED", "REVOKED", "REVIEW_CYCLE_CHANGED"})
        String action,
        @Schema(description = "提交时读取的授权修订号")
        long expectedRevision,
        @Schema(description = "新设的复核周期天数；撤销时为空", nullable = true)
        Integer reviewCycleDays,
        @Schema(description = "结果修订号；撤销时为被撤销修订号")
        long revision,
        @Schema(description = "空间 ID；角色绑定为空", nullable = true)
        Long spaceId,
        @Schema(description = "文档 ID；非文档授权为空", nullable = true)
        Long documentId,
        @Schema(description = "角色绑定目标用户 ID；非角色绑定为空", nullable = true)
        Long userId,
        @Schema(description = "角色绑定角色 ID；非角色绑定为空", nullable = true)
        Long roleId,
        @Schema(description = "ACL 主体类型：USER、ROLE 或 DEPT；角色绑定为空",
                allowableValues = {"USER", "ROLE", "DEPT"}, nullable = true)
        String principalType,
        @Schema(description = "ACL 主体 ID；角色绑定为空", nullable = true)
        Long principalId,
        @Schema(description = "ACL 权限位；角色绑定为空", nullable = true)
        String permission,
        @Schema(description = "授权到期时刻；null 表示永久或撤销后的不可用值", nullable = true,
                format = "date-time")
        OffsetDateTime expiresAt,
        @Schema(description = "当前下次复核时刻；撤销时为空", nullable = true, format = "date-time")
        OffsetDateTime reviewDueAt,
        @Schema(description = "最近一次复核确认时刻；未确认或撤销时为空", nullable = true, format = "date-time")
        OffsetDateTime lastReviewedAt,
        @Schema(description = "授权状态：ACTIVE、EXPIRED 或 REVOKED",
                allowableValues = {"ACTIVE", "EXPIRED", "REVOKED"})
        String authorizationStatus,
        @Schema(description = "复核状态：PENDING、UPCOMING_REVIEW、REVIEW_DUE、CONFIRMED 或 NOT_EVALUATED",
                allowableValues = {"PENDING", "UPCOMING_REVIEW", "REVIEW_DUE", "CONFIRMED", "NOT_EVALUATED"})
        String reviewStatus,
        @Schema(description = "是否为同一操作者对同一请求标识的已提交决定重放")
        boolean replayed
) {
}
