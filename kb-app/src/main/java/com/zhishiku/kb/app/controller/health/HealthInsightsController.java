package com.zhishiku.kb.app.controller.health;

import com.zhishiku.kb.app.domain.vo.health.KnowledgeHealthInsightsVo;
import com.zhishiku.kb.app.service.health.HealthFailure;
import com.zhishiku.kb.app.service.health.HealthInsightsReadService;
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

/** 独立单空间评分与主题需求洞察，不改变现有六类雷达 V1 响应。 */
@RestController
@RequiredArgsConstructor
@Tag(name = "知识健康洞察", description = "单空间维护评分与达到隐私门槛的主题聚合")
public class HealthInsightsController {
    private final HealthInsightsReadService insights;

    @GetMapping("/api/admin/spaces/{spaceId}/health-insights")
    @Operation(summary = "读取单空间健康评分和主题洞察",
            description = "复用健康雷达读取权限和目标空间管理资格；不返回问题正文或隐藏数量")
    @Parameter(name = "spaceId", description = "目标空间ID，正整数，最大9223372036854775807",
            in = ParameterIn.PATH, required = true)
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "R包装的评分、覆盖等级、90日主题聚合及目录修订快照",
                    useReturnTypeSchema = true),
            @ApiResponse(responseCode = "400", description = "空间ID无效或请求包含不支持的查询参数",
                    content = @Content(schema = @Schema(implementation = HealthFailureView.class))),
            @ApiResponse(responseCode = "401", description = "当前会话或认证代次无效",
                    content = @Content(schema = @Schema(implementation = HealthFailureView.class))),
            @ApiResponse(responseCode = "403", description = "当前身份不可用或缺少独立雷达读取资格",
                    content = @Content(schema = @Schema(implementation = HealthFailureView.class))),
            @ApiResponse(responseCode = "404", description = "空间不存在或当前不可管理",
                    content = @Content(schema = @Schema(implementation = HealthFailureView.class))),
            @ApiResponse(responseCode = "409", description = "目标空间已归档",
                    content = @Content(schema = @Schema(implementation = HealthFailureView.class))),
            @ApiResponse(responseCode = "503", description = "时间、授权、聚合事实或完整结果暂不可确认",
                    content = @Content(schema = @Schema(implementation = HealthFailureView.class)))
    })
    public ResponseEntity<R<KnowledgeHealthInsightsVo>> read(
            @PathVariable("spaceId")
            String spaceId,
        HttpServletRequest request
    ) {
        if (request.getQueryString() != null || !request.getParameterMap().isEmpty()) {
            throw HealthFailure.invalid();
        }
        var result = insights.read(HealthQueries.id(spaceId));
        return ResponseEntity.ok().header("Cache-Control", "no-store").body(R.ok(result));
    }

    @Schema(description = "健康洞察接口固定失败包装；data恒为空")
    public record HealthFailureView(
            @Schema(description = "统一失败业务码")
            int code,
            @Schema(description = "固定安全错误说明")
            String message,
            @Schema(description = "失败时恒为null", nullable = true)
            Object data,
            @Schema(description = "失败时恒为false")
            boolean ok
    ) {
    }
}
