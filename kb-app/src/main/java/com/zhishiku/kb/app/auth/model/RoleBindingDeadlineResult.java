package com.zhishiku.kb.app.auth.model;

import io.swagger.v3.oas.annotations.media.Schema;

import java.time.OffsetDateTime;

/**
 * 用户角色绑定期限变更回执。
 */
@Schema(name = "RoleBindingDeadlineResult", description = "用户角色绑定期限变更回执")
public record RoleBindingDeadlineResult(
        @Schema(description = "目标用户内部 ID")
        long userId,
        @Schema(description = "服务端角色内部 ID")
        long roleId,
        @Schema(description = "角色绑定授权代次 ID")
        long grantId,
        @Schema(description = "修改后的绑定修订号")
        long revision,
        @Schema(description = "修改后的到期时刻；null 表示永久", nullable = true, format = "date-time")
        OffsetDateTime expiresAt,
        @Schema(description = "修改后的下次复核时刻；缩短期限时不晚于到期时刻", format = "date-time")
        OffsetDateTime reviewDueAt,
        @Schema(description = "最近一次成功复核时间；期限修改不重置该历史", nullable = true, format = "date-time")
        OffsetDateTime lastReviewedAt,
        @Schema(description = "绑定是否有效；由数据库时间判定")
        boolean active,
        @Schema(description = "复核状态：PENDING、UPCOMING_REVIEW、REVIEW_DUE、CONFIRMED 或 EXPIRED")
        String reviewStatus,
        @Schema(description = "本次是否完成期限修改")
        boolean changed,
        @Schema(description = "是否为相同请求标识与载荷的首次成功回执重放")
        boolean replay
) {
}
