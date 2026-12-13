package com.zhishiku.kb.app.domain.vo.health;

import io.swagger.v3.oas.annotations.media.Schema;

import java.time.OffsetDateTime;
import java.util.List;

/** 仅包含当前查看者可读的固定版本候选；不返回隐藏候选数量或相似度分数。 */
@Schema(description = "当前成功扫描中按查看者授权过滤的可能相关资料对")
public record HealthScanCandidatesVo(
        @Schema(description = "目标知识空间正整数ID")
        String spaceId,
        @Schema(description = "当前成功扫描任务UUID；无成功扫描时为空", nullable = true)
        String scanId,
        @Schema(description = "当前结果成功发布时间；无成功扫描时为空", nullable = true)
        OffsetDateTime completedAt,
        @Schema(description = "是否存在完整成功扫描结果；true且candidates为空表示成功空结果")
        boolean available,
        @Schema(description = "当前查看者可访问的可能相关文档对，不含隐藏候选占位")
        List<Candidate> candidates
) {
    @Schema(description = "两份当前查看者可访问的固定版本资料；必须由人工核对")
    public record Candidate(
            @Schema(description = "固定左侧文档正整数ID")
            String leftDocumentId,
            @Schema(description = "左侧固定版本正整数ID；不会自动切换新版")
            String leftVersionId,
            @Schema(description = "左侧固定版本当前授权标题")
            String leftTitle,
            @Schema(description = "固定右侧文档正整数ID")
            String rightDocumentId,
            @Schema(description = "右侧固定版本正整数ID；不会自动切换新版")
            String rightVersionId,
            @Schema(description = "右侧固定版本当前授权标题")
            String rightTitle,
            @Schema(description = "是否有任一固定版本不再是本空间当前发布版本；过期候选不自动换版")
            boolean stale
    ) {
    }
}
