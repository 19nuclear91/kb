package com.zhishiku.kb.app.controller.health;

import com.zhishiku.kb.app.domain.vo.health.HealthScanCandidatesVo;
import com.zhishiku.kb.app.domain.vo.health.HealthScanOverviewVo;
import com.zhishiku.kb.app.service.health.HealthFailure;
import com.zhishiku.kb.app.service.health.HealthScanReadService;
import com.zhishiku.kb.app.service.impl.health.HealthQueries;
import com.zhishiku.kb.common.api.R;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.enums.ParameterIn;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

/** 当前单空间扫描状态和经逐候选授权过滤的固定版本读取。 */
@RestController
@RequiredArgsConstructor
@Tag(name = "知识健康扫描", description = "读取当前尝试和最近成功结果中的可读固定版本候选")
public class HealthScanReadController {
    private final HealthScanReadService scans;

    @GetMapping("/api/admin/spaces/{spaceId}/health-scans")
    @Operation(summary = "读取单空间最近扫描状态",
            description = "仅返回最近尝试与最近成功任务状态；要求雷达读取权限和目标空间管理资格")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "最近尝试及最近完整成功扫描状态", useReturnTypeSchema = true),
            @ApiResponse(responseCode = "400", description = "空间ID无效或请求包含不支持的查询参数",
                    content = @Content(schema = @Schema(implementation = HealthInsightsController.HealthFailureView.class))),
            @ApiResponse(responseCode = "401", description = "当前会话或认证代次无效",
                    content = @Content(schema = @Schema(implementation = HealthInsightsController.HealthFailureView.class))),
            @ApiResponse(responseCode = "403", description = "缺少独立雷达读取资格或当前身份不可用",
                    content = @Content(schema = @Schema(implementation = HealthInsightsController.HealthFailureView.class))),
            @ApiResponse(responseCode = "404", description = "空间不存在或当前不可管理",
                    content = @Content(schema = @Schema(implementation = HealthInsightsController.HealthFailureView.class))),
            @ApiResponse(responseCode = "409", description = "目标空间已归档",
                    content = @Content(schema = @Schema(implementation = HealthInsightsController.HealthFailureView.class))),
            @ApiResponse(responseCode = "503", description = "任务状态或必要授权事实暂不可确认",
                    content = @Content(schema = @Schema(implementation = HealthInsightsController.HealthFailureView.class)))
    })
    public ResponseEntity<R<HealthScanOverviewVo>> overview(
            @Parameter(name = "spaceId", description = "目标空间ID，正整数，最大9223372036854775807",
                    in = ParameterIn.PATH, required = true)
            @PathVariable("spaceId")
            String spaceId,
            HttpServletRequest request
    ) {
        rejectQuery(request);
        return ResponseEntity.ok().header("Cache-Control", "no-store")
                .body(R.ok(scans.overview(HealthQueries.id(spaceId))));
    }

    @GetMapping("/api/admin/spaces/{spaceId}/health-scans/current/candidates")
    @Operation(summary = "读取当前成功扫描的可读候选",
            description = "逐候选重新核对查看者对两份固定版本的 view 和密级；不可读候选完全隐藏，不返回隐藏数量")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "授权后固定版本标题及可能相关状态；没有成功扫描时available为false",
                    useReturnTypeSchema = true),
            @ApiResponse(responseCode = "400", description = "空间ID无效或请求包含不支持的查询参数",
                    content = @Content(schema = @Schema(implementation = HealthInsightsController.HealthFailureView.class))),
            @ApiResponse(responseCode = "401", description = "当前会话或认证代次无效",
                    content = @Content(schema = @Schema(implementation = HealthInsightsController.HealthFailureView.class))),
            @ApiResponse(responseCode = "403", description = "缺少独立雷达读取资格或当前身份不可用",
                    content = @Content(schema = @Schema(implementation = HealthInsightsController.HealthFailureView.class))),
            @ApiResponse(responseCode = "404", description = "空间不存在或当前不可管理",
                    content = @Content(schema = @Schema(implementation = HealthInsightsController.HealthFailureView.class))),
            @ApiResponse(responseCode = "409", description = "目标空间已归档",
                    content = @Content(schema = @Schema(implementation = HealthInsightsController.HealthFailureView.class))),
            @ApiResponse(responseCode = "503", description = "候选或必要授权事实暂不可确认",
                    content = @Content(schema = @Schema(implementation = HealthInsightsController.HealthFailureView.class)))
    })
    public ResponseEntity<R<HealthScanCandidatesVo>> candidates(
            @Parameter(name = "spaceId", description = "目标空间ID，正整数，最大9223372036854775807",
                    in = ParameterIn.PATH, required = true)
            @PathVariable("spaceId")
            String spaceId,
            HttpServletRequest request
    ) {
        rejectQuery(request);
        return ResponseEntity.ok().header("Cache-Control", "no-store")
                .body(R.ok(scans.currentCandidates(HealthQueries.id(spaceId))));
    }

    private static void rejectQuery(HttpServletRequest request) {
        if (request.getQueryString() != null || !request.getParameterMap().isEmpty()) {
            throw HealthFailure.invalid();
        }
    }
}
