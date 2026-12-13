package com.zhishiku.kb.app.domain.vo.health;

import io.swagger.v3.oas.annotations.media.Schema;

import java.time.OffsetDateTime;

/** 当前空间最近扫描尝试及最近成功结果，不包含发起人或扫描来源数量。 */
@Schema(description = "单空间健康扫描状态概览")
public record HealthScanOverviewVo(
        @Schema(description = "目标知识空间正整数ID")
        String spaceId,
        @Schema(description = "最近一次扫描尝试；从未启动时为空")
        Attempt latestAttempt,
        @Schema(description = "最近一次完整成功的当前结果；无成功结果时为空")
        SuccessfulScan latestSuccessfulScan
) {
    @Schema(description = "最近一次扫描尝试的固定状态事实")
    public record Attempt(
            @Schema(description = "扫描任务UUID")
            String scanId,
            @Schema(description = "任务状态：QUEUED排队、RUNNING运行、SUCCEEDED成功、FAILED失败、CANCELLED取消")
            String status,
            @Schema(description = "扫描任务受理时间，带时区")
            OffsetDateTime acceptedAt,
            @Schema(description = "扫描首次开始时间；尚未开始时为空", nullable = true)
            OffsetDateTime startedAt,
            @Schema(description = "扫描成功或失败时间；仍在运行时为空", nullable = true)
            OffsetDateTime finishedAt
    ) {
    }

    @Schema(description = "最近一次完整成功扫描的状态")
    public record SuccessfulScan(
            @Schema(description = "扫描任务UUID")
            String scanId,
            @Schema(description = "完整候选结果发布时间，带时区")
            OffsetDateTime completedAt
    ) {
    }
}
