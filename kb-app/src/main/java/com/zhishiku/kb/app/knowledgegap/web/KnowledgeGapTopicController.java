package com.zhishiku.kb.app.knowledgegap.web;

import com.zhishiku.kb.app.knowledgegap.model.KnowledgeGapTopicInputs;
import com.zhishiku.kb.app.knowledgegap.model.KnowledgeGapTopicViews;
import com.zhishiku.kb.app.knowledgegap.service.KnowledgeGapTopicAccess;
import com.zhishiku.kb.app.knowledgegap.service.KnowledgeGapTopicCatalogService;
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
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.io.IOException;
import java.util.List;

/** 全局知识问题主题目录管理；每个入口重新检查独立主题管理资格。 */
@RestController
@RequestMapping(path = "/api/admin/knowledge-gap-topics", produces = MediaType.APPLICATION_JSON_VALUE)
@Tag(name = "知识问题主题目录", description = "跨空间统一维护稳定主题身份；停用不删除既有分类")
public class KnowledgeGapTopicController {
    private final KnowledgeGapTopicAccess access;
    private final KnowledgeGapTopicCatalogService topics;

    public KnowledgeGapTopicController(KnowledgeGapTopicAccess access, KnowledgeGapTopicCatalogService topics) {
        this.access = access;
        this.topics = topics;
    }

    @GetMapping
    @Operation(summary = "读取全局知识问题主题目录", description = "包含启用和停用项；需要精确权限 knowledge:gap:topic:manage")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "全局主题目录，按名称稳定排序", useReturnTypeSchema = true),
            @ApiResponse(responseCode = "401", description = "当前登录身份无效",
                    content = @Content(schema = @Schema(implementation = KnowledgeGapTopicAdvice.Failure.class))),
            @ApiResponse(responseCode = "403", description = "缺少独立主题目录管理权限",
                    content = @Content(schema = @Schema(implementation = KnowledgeGapTopicAdvice.Failure.class))),
            @ApiResponse(responseCode = "503", description = "身份或目录查询暂不可用",
                    content = @Content(schema = @Schema(implementation = KnowledgeGapTopicAdvice.Failure.class)))
    })
    public ResponseEntity<R<List<KnowledgeGapTopicViews.Topic>>> list(HttpServletRequest request) {
        KnowledgeGapTopicInput.noQuery(request);
        access.requireManage();
        return ok(topics.list());
    }

    @PostMapping(consumes = MediaType.APPLICATION_JSON_VALUE)
    @Operation(summary = "创建全局知识问题主题", description = "名称 NFC 规范化且启用、停用项共同唯一；请求标识用于幂等",
            requestBody = @io.swagger.v3.oas.annotations.parameters.RequestBody(required = true,
                    content = @Content(schema = @Schema(implementation = KnowledgeGapTopicInputs.Create.class))))
    @ApiResponses({
            @ApiResponse(responseCode = "201", description = "首次创建成功", useReturnTypeSchema = true),
            @ApiResponse(responseCode = "200", description = "匹配请求标识的原创建回执", useReturnTypeSchema = true),
            @ApiResponse(responseCode = "400", description = "严格 JSON、主题名称或请求标识无效",
                    content = @Content(schema = @Schema(implementation = KnowledgeGapTopicAdvice.Failure.class))),
            @ApiResponse(responseCode = "401", description = "当前登录身份无效",
                    content = @Content(schema = @Schema(implementation = KnowledgeGapTopicAdvice.Failure.class))),
            @ApiResponse(responseCode = "403", description = "缺少独立主题目录管理权限",
                    content = @Content(schema = @Schema(implementation = KnowledgeGapTopicAdvice.Failure.class))),
            @ApiResponse(responseCode = "409", description = "主题名称已占用或请求标识绑定了其他操作",
                    content = @Content(schema = @Schema(implementation = KnowledgeGapTopicAdvice.Failure.class))),
            @ApiResponse(responseCode = "413", description = "请求正文超过16 KiB",
                    content = @Content(schema = @Schema(implementation = KnowledgeGapTopicAdvice.Failure.class))),
            @ApiResponse(responseCode = "503", description = "主题目录或审计暂不可用",
                    content = @Content(schema = @Schema(implementation = KnowledgeGapTopicAdvice.Failure.class)))
    })
    public ResponseEntity<R<KnowledgeGapTopicViews.Receipt>> create(
            HttpServletRequest request,
            @Parameter(name = "X-Request-Id", description = "1至128个Unicode code point 的幂等请求标识", in = ParameterIn.HEADER, required = true)
            @RequestHeader("X-Request-Id")
            String requestId
    ) throws IOException {
        KnowledgeGapTopicInput.noQuery(request);
        access.requireManage();
        String exactRequestId = exactRequestId(request, requestId);
        var receipt = topics.create(KnowledgeGapTopicInput.create(request.getInputStream()), exactRequestId);
        return ResponseEntity.status(receipt.replayed() ? 200 : 201).cacheControl(CacheControl.noStore()).body(R.ok(receipt));
    }

    @PutMapping(value = "/{topicId}", consumes = MediaType.APPLICATION_JSON_VALUE)
    @Operation(summary = "按预期版本改名主题", description = "改名保留稳定身份；主题版本与分类历史独立",
            requestBody = @io.swagger.v3.oas.annotations.parameters.RequestBody(required = true,
                    content = @Content(schema = @Schema(implementation = KnowledgeGapTopicInputs.Rename.class))))
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "主题改名成功或匹配幂等回执", useReturnTypeSchema = true),
            @ApiResponse(responseCode = "400", description = "主题ID、严格 JSON、名称、版本或请求标识无效",
                    content = @Content(schema = @Schema(implementation = KnowledgeGapTopicAdvice.Failure.class))),
            @ApiResponse(responseCode = "401", description = "当前登录身份无效",
                    content = @Content(schema = @Schema(implementation = KnowledgeGapTopicAdvice.Failure.class))),
            @ApiResponse(responseCode = "403", description = "缺少独立主题目录管理权限",
                    content = @Content(schema = @Schema(implementation = KnowledgeGapTopicAdvice.Failure.class))),
            @ApiResponse(responseCode = "404", description = "主题不存在",
                    content = @Content(schema = @Schema(implementation = KnowledgeGapTopicAdvice.Failure.class))),
            @ApiResponse(responseCode = "409", description = "名称冲突、版本变化或请求标识绑定了其他操作",
                    content = @Content(schema = @Schema(implementation = KnowledgeGapTopicAdvice.Failure.class))),
            @ApiResponse(responseCode = "413", description = "请求正文超过16 KiB",
                    content = @Content(schema = @Schema(implementation = KnowledgeGapTopicAdvice.Failure.class))),
            @ApiResponse(responseCode = "503", description = "主题目录或审计暂不可用",
                    content = @Content(schema = @Schema(implementation = KnowledgeGapTopicAdvice.Failure.class)))
    })
    public ResponseEntity<R<KnowledgeGapTopicViews.Receipt>> rename(
            @Parameter(name = "topicId", description = "全局稳定主题正整数ID，范围1至Long.MAX_VALUE", in = ParameterIn.PATH, required = true)
            @PathVariable("topicId")
            String topicId,
            HttpServletRequest request,
            @Parameter(name = "X-Request-Id", description = "1至128个Unicode code point 的幂等请求标识", in = ParameterIn.HEADER, required = true)
            @RequestHeader("X-Request-Id")
            String requestId
    ) throws IOException {
        KnowledgeGapTopicInput.noQuery(request);
        access.requireManage();
        String exactRequestId = exactRequestId(request, requestId);
        var receipt = topics.rename(KnowledgeGapTopicInput.topicId(topicId),
                KnowledgeGapTopicInput.rename(request.getInputStream()), exactRequestId);
        return ok(receipt);
    }

    @PatchMapping(value = "/{topicId}/enabled", consumes = MediaType.APPLICATION_JSON_VALUE)
    @Operation(summary = "按预期版本启用或停用主题", description = "停用保留稳定身份和既有问题分类，不提供物理删除",
            requestBody = @io.swagger.v3.oas.annotations.parameters.RequestBody(required = true,
                    content = @Content(schema = @Schema(implementation = KnowledgeGapTopicInputs.Enabled.class))))
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "主题状态更新成功或匹配幂等回执", useReturnTypeSchema = true),
            @ApiResponse(responseCode = "400", description = "主题ID、严格 JSON、状态、版本或请求标识无效",
                    content = @Content(schema = @Schema(implementation = KnowledgeGapTopicAdvice.Failure.class))),
            @ApiResponse(responseCode = "401", description = "当前登录身份无效",
                    content = @Content(schema = @Schema(implementation = KnowledgeGapTopicAdvice.Failure.class))),
            @ApiResponse(responseCode = "403", description = "缺少独立主题目录管理权限",
                    content = @Content(schema = @Schema(implementation = KnowledgeGapTopicAdvice.Failure.class))),
            @ApiResponse(responseCode = "404", description = "主题不存在",
                    content = @Content(schema = @Schema(implementation = KnowledgeGapTopicAdvice.Failure.class))),
            @ApiResponse(responseCode = "409", description = "状态未变化、版本变化或请求标识绑定了其他操作",
                    content = @Content(schema = @Schema(implementation = KnowledgeGapTopicAdvice.Failure.class))),
            @ApiResponse(responseCode = "413", description = "请求正文超过16 KiB",
                    content = @Content(schema = @Schema(implementation = KnowledgeGapTopicAdvice.Failure.class))),
            @ApiResponse(responseCode = "503", description = "主题目录或审计暂不可用",
                    content = @Content(schema = @Schema(implementation = KnowledgeGapTopicAdvice.Failure.class)))
    })
    public ResponseEntity<R<KnowledgeGapTopicViews.Receipt>> enabled(
            @Parameter(name = "topicId", description = "全局稳定主题正整数ID，范围1至Long.MAX_VALUE", in = ParameterIn.PATH, required = true)
            @PathVariable("topicId")
            String topicId,
            HttpServletRequest request,
            @Parameter(name = "X-Request-Id", description = "1至128个Unicode code point 的幂等请求标识", in = ParameterIn.HEADER, required = true)
            @RequestHeader("X-Request-Id")
            String requestId
    ) throws IOException {
        KnowledgeGapTopicInput.noQuery(request);
        access.requireManage();
        String exactRequestId = exactRequestId(request, requestId);
        var receipt = topics.setEnabled(KnowledgeGapTopicInput.topicId(topicId),
                KnowledgeGapTopicInput.enabled(request.getInputStream()), exactRequestId);
        return ok(receipt);
    }

    private static String exactRequestId(HttpServletRequest request, String boundRequestId) {
        String exact = KnowledgeGapTopicInput.requestId(request);
        if (!exact.equals(boundRequestId)) {
            throw KnowledgeGapTopicInputs.invalid();
        }
        return exact;
    }

    private static <T> ResponseEntity<R<T>> ok(T value) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(R.ok(value));
    }
}
