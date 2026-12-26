package com.zhishiku.kb.app.auth.web.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Positive;

import java.time.OffsetDateTime;

/**
 * 明确修改一条用户—角色绑定的到期时刻。
 */
@Schema(name = "RoleBindingDeadlineRequest", description = "管理角色绑定期限变更请求")
public record RoleBindingDeadlineRequest(
        @Schema(description = "读取绑定时获得的修订号；不一致时返回并发冲突", requiredMode = Schema.RequiredMode.REQUIRED)
        @Positive
        long expectedRevision,
        @Schema(description = "新的到期时刻，ISO-8601 带偏移格式；null 表示明确改为永久", nullable = true,
                format = "date-time")
        OffsetDateTime expiresAt,
        @Schema(description = "幂等请求标识；可在请求体或 X-Request-Id 头中提供，至少提供一处", nullable = true)
        String requestId
) {
}
