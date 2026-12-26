package com.zhishiku.kb.app.space.web.dto;

import com.zhishiku.kb.common.security.PrincipalType;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;

import java.time.OffsetDateTime;

/** 明确修改单条空间 ACL 的授权到期时刻。 */
@Schema(description = "空间授权期限变更请求；提交时必须绑定授权修订与请求标识")
public record SpaceAclDeadlineRequest(
        @Schema(description = "主体类型：USER 用户、ROLE 角色、DEPT 部门", requiredMode = Schema.RequiredMode.REQUIRED)
        @NotNull
        PrincipalType principalType,
        @Schema(description = "主体正整数 ID", requiredMode = Schema.RequiredMode.REQUIRED)
        @Positive
        long principalId,
        @Schema(description = "权限位：view、download、edit、review、comment 或 manage", requiredMode = Schema.RequiredMode.REQUIRED)
        @NotNull
        String permission,
        @Schema(description = "读取授权时获得的修订号；不一致时服务端返回并发冲突", requiredMode = Schema.RequiredMode.REQUIRED)
        @Positive
        long expectedRevision,
        @Schema(description = "新到期时刻，ISO-8601 带偏移格式；null 表示明确改为永久", nullable = true)
        OffsetDateTime expiresAt,
        @Schema(description = "幂等请求标识；可在请求体或 X-Request-Id 头中提供，至少提供一处", nullable = true)
        String requestId
) {
}
