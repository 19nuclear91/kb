package com.zhishiku.kb.app.controller.conflict;

import cn.dev33.satoken.stp.StpUtil;
import com.zhishiku.kb.app.domain.req.conflict.ConflictRequests;
import com.zhishiku.kb.app.domain.vo.conflict.ConflictViews;
import com.zhishiku.kb.app.service.impl.conflict.ConflictCancelService;
import com.zhishiku.kb.app.service.impl.conflict.ConflictContentService;
import com.zhishiku.kb.common.api.R;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** 本人检查的最小生命周期操作，不返回来源或疑点正文。 */
@RestController
@RequiredArgsConstructor
@RequestMapping(path = ConflictAdmissionController.PATH, produces = MediaType.APPLICATION_JSON_VALUE)
@Tag(name = "个人冲突检查生命周期", description = "以当前有效身份取消本人的检查")
public class ConflictLifecycleController {
    private final ConflictCancelService cancellations;
    private final ConflictContentService contents;

    @PostMapping(path = "/{checkId}/cancel", consumes = MediaType.APPLICATION_JSON_VALUE)
    @Operation(summary = "取消本人尚未结束的检查", description = "仅核验有效身份和本人归属；已完成比较对保留原事实，已结束时返回原终态。相同请求UUID不重复取消。",
            requestBody = @io.swagger.v3.oas.annotations.parameters.RequestBody(required = true,
                    content = @Content(schema = @Schema(implementation = ConflictRequests.Command.class))))
    @ApiResponse(responseCode = "200", description = "原检查最小执行回执，区分取消胜出与检查已结束", useReturnTypeSchema = true)
    @ApiResponse(responseCode = "400", description = "ID、命令UUID或请求字段无效")
    @ApiResponse(responseCode = "401", description = "当前身份无效或需要重新认证")
    @ApiResponse(responseCode = "403", description = "账号或部门停用，或要求修改密码")
    @ApiResponse(responseCode = "404", description = "检查不存在、内容已到期或不属于当前本人")
    @ApiResponse(responseCode = "409", description = "原命令UUID已绑定其他意图或已退役")
    @ApiResponse(responseCode = "413", description = "取消载荷超过1 KiB")
    @ApiResponse(responseCode = "503", description = "依赖暂不可用，须核对原请求")
    public ResponseEntity<R<ConflictViews.ExecutionReceipt>> cancel(
            @Parameter(name = "checkId", required = true, description = "本人检查ID，正十进制字符串，最大为Java Long正数上限")
            @PathVariable
            String checkId,
            HttpServletRequest request) {
        var receipt = cancellations.cancel(StpUtil.getTokenValue(), ConflictInput.id(checkId), ConflictInput.command(request));
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(R.ok(receipt));
    }

    @PostMapping(path = "/{checkId}/content-deletion", consumes = MediaType.APPLICATION_JSON_VALUE)
    @Operation(summary = "提前删除本人已终结且已结算检查内容", description = "清除来源、证据、疑点和复核正文；保留必要用量及永久请求摘要墓碑。仅要求有效身份和本人归属。",
            requestBody = @io.swagger.v3.oas.annotations.parameters.RequestBody(required = true,
                    content = @Content(schema = @Schema(implementation = ConflictRequests.Command.class))))
    @ApiResponse(responseCode = "200", description = "内容已清理的最小回执；重复删除UUID返回原清理事实", useReturnTypeSchema = true)
    @ApiResponse(responseCode = "400", description = "请求UUID或检查ID无效")
    @ApiResponse(responseCode = "401", description = "当前身份无效")
    @ApiResponse(responseCode = "403", description = "当前主体已停用或需要修改密码")
    @ApiResponse(responseCode = "404", description = "检查不存在或非本人")
    @ApiResponse(responseCode = "409", description = "执行未终结、结算待核对或请求UUID冲突")
    @ApiResponse(responseCode = "413", description = "命令请求超过1 KiB")
    @ApiResponse(responseCode = "503", description = "依赖暂不可用，须核对原请求")
    public ResponseEntity<R<ConflictViews.CommandReceipt>> delete(
            @Parameter(name = "checkId", required = true, description = "本人检查正十进制ID字符串")
            @PathVariable
            String checkId,
            HttpServletRequest request) {
        var receipt = contents.delete(StpUtil.getTokenValue(), ConflictInput.id(checkId), ConflictInput.command(request));
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(R.ok(receipt));
    }
}
