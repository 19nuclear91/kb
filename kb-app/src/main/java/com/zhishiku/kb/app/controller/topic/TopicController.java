package com.zhishiku.kb.app.controller.topic;

import cn.dev33.satoken.stp.StpUtil;
import com.zhishiku.kb.app.domain.req.topic.TopicRequests;
import com.zhishiku.kb.app.domain.vo.topic.TopicViews;
import com.zhishiku.kb.app.enums.topic.TopicError;
import com.zhishiku.kb.app.service.topic.TopicFailure;
import com.zhishiku.kb.app.service.topic.TopicWorkspaceService;
import com.zhishiku.kb.common.api.R;
import com.zhishiku.kb.common.enums.topic.TopicScopeType;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.io.IOException;

/** 仅本人可访问的专题创建与不可变范围；原会话控制器承载历史和删除。 */
@RestController
@RequiredArgsConstructor
@RequestMapping(path = "/api/conversations", produces = MediaType.APPLICATION_JSON_VALUE)
@ConditionalOnProperty(prefix = "kb.conversation", name = "enabled", havingValue = "true")
@Tag(name = "私有专题研究", description = "在固定空间或文档集合中持续问答，范围创建后不可编辑")
@ApiResponse(responseCode = "401", description = "未登录或认证会话已失效")
@ApiResponse(responseCode = "403", description = "身份停用或必须先修改密码")
@ApiResponse(responseCode = "400", description = "输入、字段类型或游标不合法")
@ApiResponse(responseCode = "503", description = "功能、依赖或范围完整性暂不可用")
public class TopicController {
    private final TopicWorkspaceService service;

    @GetMapping("/topic-options")
    @Operation(summary = "读取专题创建开关及选择数量上限")
    @ApiResponse(responseCode = "200", description = "当前创建配置，关闭时仍允许读取已有专题", useReturnTypeSchema = true)
    public ResponseEntity<R<TopicViews.Options>> options(HttpServletRequest request) {
        noQuery(request);
        return ok(service.options(StpUtil.getLoginIdAsLong()));
    }

    @PostMapping(path = "/topics", consumes = MediaType.APPLICATION_JSON_VALUE)
    @Operation(summary = "创建本人固定范围专题", description = "范围整次验证并原子保存，匹配重放仅返回原会话身份。",
            requestBody = @io.swagger.v3.oas.annotations.parameters.RequestBody(required = true,
                    content = @Content(schema = @Schema(implementation = TopicRequests.Create.class))))
    @ApiResponse(responseCode = "201", description = "首次创建成功", useReturnTypeSchema = true)
    @ApiResponse(responseCode = "200", description = "原创建意图匹配重放，未重新创建", useReturnTypeSchema = true)
    @ApiResponse(responseCode = "404", description = "选择含不可访问资源或原专题已删除")
    @ApiResponse(responseCode = "409", description = "同一请求标识已绑定其他创建意图")
    @ApiResponse(responseCode = "413", description = "请求正文超过16 KiB")
    public ResponseEntity<R<TopicViews.Created>> create(
            HttpServletRequest request,
            @Parameter(name = "X-Request-Id", description = "1至128码点的幂等请求标识；正文未提供时必需，同时提供须一致")
            @RequestHeader(value = "X-Request-Id", required = false)
            String requestId
    ) throws IOException {
        noQuery(request);
        long user = StpUtil.getLoginIdAsLong();
        var result = service.create(user, TopicInput.create(request.getInputStream(), requestId));
        return ResponseEntity.status(result.replayed() ? 200 : 201).cacheControl(CacheControl.noStore()).body(R.ok(result));
    }

    @PostMapping(path = "/topic-candidates/spaces", consumes = MediaType.APPLICATION_JSON_VALUE)
    @Operation(summary = "分页选择当前有可检索资料的空间", description = "关键词仅在正文传递；每页重核当前授权。",
            requestBody = @io.swagger.v3.oas.annotations.parameters.RequestBody(required = true,
                    content = @Content(schema = @Schema(implementation = TopicRequests.Candidates.class))))
    @ApiResponse(responseCode = "200", description = "已授权的空间候选，不授予整个空间阅读资格", useReturnTypeSchema = true)
    @ApiResponse(responseCode = "413", description = "请求正文超过16 KiB")
    @ApiResponse(responseCode = "429", description = "调用者检索容量已满")
    public ResponseEntity<R<TopicViews.Candidates>> spaces(HttpServletRequest request) throws IOException {
        return candidates(request, TopicScopeType.SPACES);
    }

    @PostMapping(path = "/topic-candidates/documents", consumes = MediaType.APPLICATION_JSON_VALUE)
    @Operation(summary = "跨空间分页选择当前可检索文档", description = "候选具有当前发布分块，文档例外阅读权限同样适用。",
            requestBody = @io.swagger.v3.oas.annotations.parameters.RequestBody(required = true,
                    content = @Content(schema = @Schema(implementation = TopicRequests.Candidates.class))))
    @ApiResponse(responseCode = "200", description = "已授权的跨空间文档候选，不含正文", useReturnTypeSchema = true)
    @ApiResponse(responseCode = "413", description = "请求正文超过16 KiB")
    @ApiResponse(responseCode = "429", description = "调用者检索容量已满")
    public ResponseEntity<R<TopicViews.Candidates>> documents(HttpServletRequest request) throws IOException {
        return candidates(request, TopicScopeType.DOCUMENTS);
    }

    @GetMapping("/{id}/topic-scope")
    @Operation(summary = "读取本人专题的固定范围及当前可见名称")
    @ApiResponse(responseCode = "200", description = "原选择顺序及当前获准名称，不可用项为通用占位", useReturnTypeSchema = true)
    @ApiResponse(responseCode = "404", description = "他人、已删、不存在或普通会话，无专题范围")
    public ResponseEntity<R<TopicViews.Scope>> scope(
            @Parameter(name = "id", required = true, description = "本人专题的正整数会话ID，规范十进制字符串")
            @PathVariable
            String id,
            HttpServletRequest request
    ) {
        noQuery(request);
        return ok(service.scope(StpUtil.getLoginIdAsLong(), TopicInput.id(id)));
    }

    private ResponseEntity<R<TopicViews.Candidates>> candidates(HttpServletRequest request, TopicScopeType type) throws IOException {
        noQuery(request);
        long user = StpUtil.getLoginIdAsLong();
        return ok(service.candidates(user, type, TopicInput.candidates(request.getInputStream())));
    }

    private static void noQuery(HttpServletRequest request) {
        if (request.getQueryString() != null) {
            throw new TopicFailure(TopicError.INVALID_INPUT);
        }
    }

    private static <T> ResponseEntity<R<T>> ok(T value) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(R.ok(value));
    }
}
