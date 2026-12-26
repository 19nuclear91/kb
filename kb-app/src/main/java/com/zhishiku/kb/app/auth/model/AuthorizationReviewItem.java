package com.zhishiku.kb.app.auth.model;

import io.swagger.v3.oas.annotations.media.Schema;

import java.time.OffsetDateTime;

/**
 * 授权复核清单中的最小单条授权摘要，不包含主体名称、资源名称或成员关系。
 */
@Schema(name = "AuthorizationReviewItem", description = "当前可管理范围内的最小授权复核摘要")
public record AuthorizationReviewItem(
        @Schema(description = "授权类型：SPACE_ACL、DOCUMENT_ACL 或 USER_ROLE")
        String authorizationType,
        @Schema(description = "稳定授权来源 ID；用户角色绑定使用 grant_id")
        long grantId,
        @Schema(description = "授权来源当前修订号")
        long revision,
        @Schema(description = "空间 ACL 的空间 ID；文档例外显示当前所属空间 ID", nullable = true)
        Long spaceId,
        @Schema(description = "文档例外的文档内部 ID", nullable = true)
        Long documentId,
        @Schema(description = "用户角色绑定的目标用户内部 ID", nullable = true)
        Long userId,
        @Schema(description = "用户角色绑定的服务端角色内部 ID", nullable = true)
        Long roleId,
        @Schema(description = "空间/文档 ACL 主体类型：USER、ROLE 或 DEPT", nullable = true)
        String principalType,
        @Schema(description = "空间/文档 ACL 主体内部 ID", nullable = true)
        Long principalId,
        @Schema(description = "空间/文档 ACL 权限位：view、download、edit、review、comment 或 manage",
                nullable = true)
        String permission,
        @Schema(description = "授权到期时刻；null 表示永久", nullable = true, format = "date-time")
        OffsetDateTime expiresAt,
        @Schema(description = "下一次复核到期时刻", format = "date-time")
        OffsetDateTime reviewDueAt,
        @Schema(description = "最近一次复核确认时刻；从未确认时为空", nullable = true, format = "date-time")
        OffsetDateTime lastReviewedAt,
        @Schema(description = "授权有效状态：ACTIVE、EXPIRED 或 REVOKED")
        String authorizationStatus,
        @Schema(description = "复核状态：PENDING、UPCOMING_REVIEW、REVIEW_DUE、CONFIRMED 或 NOT_EVALUATED")
        String reviewStatus
) {
}
