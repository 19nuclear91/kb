package com.zhishiku.kb.app.domain.vo.health;

import io.swagger.v3.oas.annotations.media.Schema;

import java.time.OffsetDateTime;

/** 单空间扫描受理状态，不包含发起人、隐藏来源数量或文档内容。 */
@Schema(description = "单空间异步扫描状态")
public record HealthScanStatusVo(
        @Schema(description = "扫描任务UUID")
        String scanId,
        @Schema(description = "固定所属知识空间正整数ID")
        String spaceId,
        @Schema(description = "任务状态：QUEUED排队、RUNNING运行、SUCCEEDED成功、FAILED失败、CANCELLED取消")
        String status,
        @Schema(description = "服务端扫描受理时间，带时区")
        OffsetDateTime acceptedAt,
        @Schema(description = "是否为同一请求标识的原受理回执")
        boolean replayed
) {
}
