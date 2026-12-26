package com.zhishiku.kb.app.auth.web.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;

import java.time.OffsetDateTime;

/**
 * 分配角色请求。
 *
 * @param roleId           角色内部 ID，必须存在于服务端角色表
 * @param expiresAt       管理角色绑定到期时间；null 表示永久
 * @param reviewCycleDays 管理角色绑定复核周期，可选 90、180 或 365 天
 * @param requestId       幂等请求标识
 */
@Schema(name = "RoleAssignmentRequest", description = "分配角色请求")
public record RoleAssignmentRequest(
        @Schema(description = "角色内部 ID", example = "2")
        @NotNull
        @Positive
        Long roleId,
        @Schema(description = "管理角色绑定到期时刻，ISO-8601 带偏移格式；null 表示永久，普通角色不接受期限",
                nullable = true, format = "date-time")
        OffsetDateTime expiresAt,
        @Schema(description = "管理角色复核周期，可选 90、180 或 365 天；省略时使用服务端默认值", nullable = true,
                allowableValues = {"90", "180", "365"})
        Integer reviewCycleDays,
        @Schema(description = "同一操作域内的幂等请求标识；可由 X-Request-Id 请求头代替")
        String requestId) {
}
