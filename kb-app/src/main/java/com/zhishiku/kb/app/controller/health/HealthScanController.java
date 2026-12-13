package com.zhishiku.kb.app.controller.health;

import cn.dev33.satoken.stp.StpUtil;
import com.zhishiku.kb.app.domain.vo.health.HealthScanStatusVo;
import com.zhishiku.kb.app.service.impl.health.HealthQueries;
import com.zhishiku.kb.app.service.impl.health.HealthScanCommandService;
import com.zhishiku.kb.app.service.health.HealthFailure;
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
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

/** 单空间相似度扫描只能由当前合格管理员显式发起。 */
@RestController
@RequiredArgsConstructor
@Tag(name = "知识健康扫描", description = "显式启动有界异步扫描并生成固定版本的可能相关候选")
public class HealthScanController {
    private final HealthScanCommandService scans;

    @PostMapping("/api/admin/spaces/{spaceId}/health-scans")
    @Operation(summary = "显式启动单空间相似度扫描",
            description = "要求雷达读取、独立扫描权限和目标空间管理资格；不接受来源列表或相似度阈值")
    @Parameter(name = "spaceId", description = "目标空间ID，正整数，最大9223372036854775807",
            in = ParameterIn.PATH, required = true)
    @Parameter(name = "X-Request-Id", description = "本次创建意图UUID；同一意图重试返回原扫描状态",
            in = ParameterIn.HEADER, required = true, schema = @Schema(format = "uuid"))
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "匹配重放，返回原异步任务状态", useReturnTypeSchema = true),
            @ApiResponse(responseCode = "201", description = "扫描受理成功，任务进入QUEUED", useReturnTypeSchema = true),
            @ApiResponse(responseCode = "400", description = "空间ID或请求标识无效",
                    content = @Content(schema = @Schema(implementation = HealthInsightsController.HealthFailureView.class))),
            @ApiResponse(responseCode = "401", description = "当前会话或认证代次无效",
                    content = @Content(schema = @Schema(implementation = HealthInsightsController.HealthFailureView.class))),
            @ApiResponse(responseCode = "403", description = "缺少雷达读取、独立扫描或目标空间管理资格",
                    content = @Content(schema = @Schema(implementation = HealthInsightsController.HealthFailureView.class))),
            @ApiResponse(responseCode = "404", description = "空间不存在或当前不可管理",
                    content = @Content(schema = @Schema(implementation = HealthInsightsController.HealthFailureView.class))),
            @ApiResponse(responseCode = "409", description = "空间已有活动扫描或请求标识被其他意图使用",
                    content = @Content(schema = @Schema(implementation = HealthInsightsController.HealthFailureView.class))),
            @ApiResponse(responseCode = "503", description = "扫描配置、profile、空间索引或有界执行容量暂不可用",
                    content = @Content(schema = @Schema(implementation = HealthInsightsController.HealthFailureView.class)))
    })
    public ResponseEntity<R<HealthScanStatusVo>> create(
            @Parameter(name = "spaceId", description = "目标空间ID，正整数，最大9223372036854775807",
                    in = ParameterIn.PATH, required = true)
            @PathVariable("spaceId")
            String spaceId,
            @Parameter(name = "X-Request-Id", description = "本次创建意图UUID；同一意图重试返回原扫描状态",
                    in = ParameterIn.HEADER, required = true, schema = @Schema(format = "uuid"))
            @RequestHeader("X-Request-Id")
            String requestId,
            HttpServletRequest request
    ) {
        if (request.getQueryString() != null || !request.getParameterMap().isEmpty()) {
            throw HealthFailure.invalid();
        }
        var receipt = scans.create(HealthQueries.id(spaceId), StpUtil.getTokenValue(), requestId);
        return ResponseEntity.status(receipt.replayed() ? 200 : 201).header("Cache-Control", "no-store")
                .body(R.ok(receipt));
    }
}
