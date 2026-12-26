package com.zhishiku.kb.app.auth.model;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Positive;

/**
 * 授权复核决定的修订绑定与可选复核周期。
 */
@Schema(name = "AuthorizationReviewCommandRequest", description = "绑定授权修订的复核决定请求")
public record AuthorizationReviewCommandRequest(
        @Schema(description = "页面读取授权时的当前修订号，必须大于 0", minimum = "1")
        @Positive
        long expectedRevision,
        @Schema(description = "下次复核周期天数：90、180 或 365；确认时省略采用服务端默认值，撤销时省略",
                allowableValues = {"90", "180", "365"}, nullable = true)
        Integer reviewCycleDays
) {
}
