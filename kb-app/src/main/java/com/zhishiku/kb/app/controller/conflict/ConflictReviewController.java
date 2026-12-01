package com.zhishiku.kb.app.controller.conflict;

import cn.dev33.satoken.stp.StpUtil;
import com.zhishiku.kb.app.domain.req.conflict.ConflictRequests;
import com.zhishiku.kb.app.domain.vo.conflict.ConflictViews;
import com.zhishiku.kb.app.service.impl.conflict.ConflictReviewService;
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
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequiredArgsConstructor
@RequestMapping(path = ConflictAdmissionController.PATH + "/{checkId}/findings/{findingId}/reviews", produces = MediaType.APPLICATION_JSON_VALUE)
@Tag(name = "个人冲突检查复核", description = "只保存本人的判断，不改变资料发布事实")
public class ConflictReviewController {
    private final ConflictReviewService reviews;

    @PostMapping(consumes = MediaType.APPLICATION_JSON_VALUE)
    @Operation(summary = "追加本人复核修订", description = "要求主文档view/edit、参考view及原证据当前可核验。相同请求UUID精确重放；旧修订并发写入返回冲突。",
            requestBody = @io.swagger.v3.oas.annotations.parameters.RequestBody(required = true,
                    content = @Content(schema = @Schema(implementation = ConflictRequests.Review.class))))
    @ApiResponse(responseCode = "200", description = "已保存的原复核修订", useReturnTypeSchema = true)
    @ApiResponse(responseCode = "400", description = "请求字段、标识或原因长度无效")
    @ApiResponse(responseCode = "401", description = "当前身份无效")
    @ApiResponse(responseCode = "403", description = "当前身份或编辑资格不足")
    @ApiResponse(responseCode = "404", description = "目标不存在、非本人或来源不可读")
    @ApiResponse(responseCode = "409", description = "原来源已变化、证据无法核验、修订冲突或请求UUID载荷冲突")
    @ApiResponse(responseCode = "413", description = "请求体超过16 KiB")
    @ApiResponse(responseCode = "503", description = "依赖故障，须核对原请求")
    public ResponseEntity<R<ConflictViews.ReviewDetail>> save(
            @Parameter(name = "checkId", required = true, description = "本人检查正十进制ID字符串")
            @PathVariable
            String checkId,
            @Parameter(name = "findingId", required = true, description = "原检查内疑点正十进制ID字符串")
            @PathVariable
            String findingId,
            HttpServletRequest request) {
        return ok(reviews.save(StpUtil.getTokenValue(), ConflictInput.id(checkId), ConflictInput.id(findingId), ConflictInput.review(request)));
    }

    @GetMapping
    @Operation(summary = "读取本人复核历史", description = "重新核验双方view及原证据，来源更新后仍可只读回看原意见。")
    @ApiResponse(responseCode = "200", description = "按修订号升序的原意见历史", useReturnTypeSchema = true)
    @ApiResponse(responseCode = "400", description = "标识无效")
    @ApiResponse(responseCode = "401", description = "当前身份无效")
    @ApiResponse(responseCode = "403", description = "主体已停用或必须改密")
    @ApiResponse(responseCode = "404", description = "疑点不可见或原证据不可核验")
    @ApiResponse(responseCode = "503", description = "依赖暂不可用")
    public ResponseEntity<R<List<ConflictViews.ReviewDetail>>> history(
            @Parameter(name = "checkId", required = true, description = "本人检查正十进制ID字符串")
            @PathVariable
            String checkId,
            @Parameter(name = "findingId", required = true, description = "原疑点正十进制ID字符串")
            @PathVariable
            String findingId) {
        return ok(reviews.history(StpUtil.getTokenValue(), ConflictInput.id(checkId), ConflictInput.id(findingId)));
    }

    private static <T> ResponseEntity<R<T>> ok(T value) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(R.ok(value));
    }
}
