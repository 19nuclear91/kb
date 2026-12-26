package com.zhishiku.kb.app.auth.model;

import io.swagger.v3.oas.annotations.media.Schema;

import java.time.OffsetDateTime;

/**
 * 用户角色绑定的受保护管理投影；仅显式标记为管理范围的绑定返回期限与复核事实。
 */
@Schema(name = "UserRoleBindingSummary", description = "用户角色绑定及管理角色期限复核摘要")
public record UserRoleBindingSummary(
        @Schema(description = "服务端角色内部 ID")
        long roleId,
        @Schema(description = "服务端稳定角色编码")
        String code,
        @Schema(description = "服务端角色名称")
        String name,
        @Schema(description = "角色是否含权限目录显式标记的管理复核权限")
        boolean managementReviewScope,
        @Schema(description = "角色绑定授权代次 ID")
        long grantId,
        @Schema(description = "管理角色绑定到期时刻；null 表示永久，普通角色为 null", nullable = true,
                format = "date-time")
        OffsetDateTime expiresAt,
        @Schema(description = "管理角色绑定下次复核到期时刻，按数据库时间计算", nullable = true, format = "date-time")
        OffsetDateTime reviewDueAt,
        @Schema(description = "最近一次成功复核时间；从未确认时为空", nullable = true, format = "date-time")
        OffsetDateTime lastReviewedAt,
        @Schema(description = "绑定修订号；期限变更或过期重授后递增")
        long revision,
        @Schema(description = "管理角色绑定当前是否有效；普通角色为 null", nullable = true)
        Boolean active,
        @Schema(description = "管理角色复核状态：PENDING、UPCOMING_REVIEW、REVIEW_DUE、CONFIRMED 或 EXPIRED；普通角色为 null",
                nullable = true)
        String reviewStatus
) {
}
