package com.zhishiku.kb.app.knowledgegap.web;

import com.zhishiku.kb.app.knowledgegap.model.KnowledgeGapTopicInputs;
import com.zhishiku.kb.app.knowledgegap.model.KnowledgeGapTopicViews;
import com.zhishiku.kb.app.knowledgegap.service.KnowledgeGapTopicClassificationService;
import com.zhishiku.kb.common.api.R;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.Parameters;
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
import org.springframework.util.MultiValueMap;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.io.IOException;
import java.util.List;

/** 普通问题详情使用的启用主题候选、分类写入及当前可读分类历史。 */
@RestController
@RequestMapping(produces = MediaType.APPLICATION_JSON_VALUE)
@Tag(name = "知识问题人工主题分类", description = "主题分类独立于问题工作流版本，历史只保存主题身份和操作者事实")
public class KnowledgeGapTopicClassificationController {
    private final KnowledgeGapTopicClassificationService classifications;

    public KnowledgeGapTopicClassificationController(KnowledgeGapTopicClassificationService classifications) {
        this.classifications = classifications;
    }

    @GetMapping("/api/knowledge-gaps/topics")
    @Operation(summary = "读取可用于问题分类的启用主题", description = "要求当前有效身份；停用主题不出现在新分类候选中")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "全局启用主题，不授予无权问题单的读取资格",
                    useReturnTypeSchema = true),
            @ApiResponse(responseCode = "401", description = "当前登录身份无效",
                    content = @Content(schema = @Schema(implementation = KnowledgeGapTopicAdvice.Failure.class))),
            @ApiResponse(responseCode = "403", description = "身份停用、强制改密或无法访问",
                    content = @Content(schema = @Schema(implementation = KnowledgeGapTopicAdvice.Failure.class))),
            @ApiResponse(responseCode = "503", description = "主题目录暂不可用",
                    content = @Content(schema = @Schema(implementation = KnowledgeGapTopicAdvice.Failure.class)))
    })
    public ResponseEntity<R<List<KnowledgeGapTopicViews.Topic>>> enabledTopics(HttpServletRequest request) {
        KnowledgeGapTopicInput.noQuery(request);
        return ok(classifications.enabledTopics());
    }

    @GetMapping("/api/knowledge-gaps/{gapId}/topic-history")
    @Operation(summary = "读取当前主主题和有界分类历史", description = "每次按当前问题可见资格核验；不返回问题正文或工作流事件")
    @Parameter(name = "gapId", description = "问题单正整数ID，范围1至Long.MAX_VALUE", in = ParameterIn.PATH, required = true)
    @Parameters({
            @Parameter(name = "limit", description = "本页分类历史条数，默认20，范围1至100", in = ParameterIn.QUERY),
            @Parameter(name = "cursor", description = "绑定当前操作者和问题目标的下一页游标", in = ParameterIn.QUERY)
    })
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "当前主题修订及按修订号正序排列的分类历史页",
                    useReturnTypeSchema = true),
            @ApiResponse(responseCode = "400", description = "问题ID、游标或分页参数无效",
                    content = @Content(schema = @Schema(implementation = KnowledgeGapTopicAdvice.Failure.class))),
            @ApiResponse(responseCode = "401", description = "当前登录身份无效",
                    content = @Content(schema = @Schema(implementation = KnowledgeGapTopicAdvice.Failure.class))),
            @ApiResponse(responseCode = "403", description = "当前身份不可读取该问题",
                    content = @Content(schema = @Schema(implementation = KnowledgeGapTopicAdvice.Failure.class))),
            @ApiResponse(responseCode = "404", description = "问题不存在或当前不可访问",
                    content = @Content(schema = @Schema(implementation = KnowledgeGapTopicAdvice.Failure.class))),
            @ApiResponse(responseCode = "503", description = "问题或分类历史暂不可用",
                    content = @Content(schema = @Schema(implementation = KnowledgeGapTopicAdvice.Failure.class)))
    })
    public ResponseEntity<R<KnowledgeGapTopicViews.HistoryPage>> history(
            @PathVariable("gapId")
            String gapId,
            @RequestParam
            MultiValueMap<String, String> parameters
    ) {
        return ok(classifications.history(gapId, parameters));
    }

    @PatchMapping(value = "/api/knowledge-gaps/{gapId}/topic", consumes = MediaType.APPLICATION_JSON_VALUE)
    @Operation(summary = "设置、修改或清除问题主主题", description = "需要当前 assign+问题可见或当前合格负责人；按独立主题修订幂等提交",
            requestBody = @io.swagger.v3.oas.annotations.parameters.RequestBody(required = true,
                    content = @Content(schema = @Schema(implementation = KnowledgeGapTopicInputs.Classification.class))))
    @Parameter(name = "gapId", description = "问题单正整数ID，范围1至Long.MAX_VALUE", in = ParameterIn.PATH, required = true)
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "分类变化或原请求匹配重放的最小回执",
                    useReturnTypeSchema = true),
            @ApiResponse(responseCode = "400", description = "问题ID、严格JSON、主题ID、修订号或请求标识无效",
                    content = @Content(schema = @Schema(implementation = KnowledgeGapTopicAdvice.Failure.class))),
            @ApiResponse(responseCode = "401", description = "当前登录身份无效",
                    content = @Content(schema = @Schema(implementation = KnowledgeGapTopicAdvice.Failure.class))),
            @ApiResponse(responseCode = "403", description = "缺少当前问题分类资格",
                    content = @Content(schema = @Schema(implementation = KnowledgeGapTopicAdvice.Failure.class))),
            @ApiResponse(responseCode = "404", description = "问题不存在或当前不可访问",
                    content = @Content(schema = @Schema(implementation = KnowledgeGapTopicAdvice.Failure.class))),
            @ApiResponse(responseCode = "409", description = "问题已终态、主题停用或分类修订已变化",
                    content = @Content(schema = @Schema(implementation = KnowledgeGapTopicAdvice.Failure.class))),
            @ApiResponse(responseCode = "413", description = "请求正文超过16 KiB",
                    content = @Content(schema = @Schema(implementation = KnowledgeGapTopicAdvice.Failure.class))),
            @ApiResponse(responseCode = "503", description = "分类命令暂不可用",
                    content = @Content(schema = @Schema(implementation = KnowledgeGapTopicAdvice.Failure.class)))
    })
    public ResponseEntity<R<KnowledgeGapTopicViews.ClassificationReceipt>> classify(
            @PathVariable("gapId")
            String gapId,
            HttpServletRequest request,
            @Parameter(name = "X-Request-Id", description = "1至128个Unicode code point的幂等请求标识", in = ParameterIn.HEADER, required = true)
            @RequestHeader("X-Request-Id")
            String requestId
    ) throws IOException {
        KnowledgeGapTopicInput.noQuery(request);
        long parsedGapId = KnowledgeGapTopicInput.topicId(gapId);
        classifications.requireClassificationAccess(parsedGapId);
        String exactRequestId = KnowledgeGapTopicInput.requestId(request);
        if (!exactRequestId.equals(requestId)) {
            throw KnowledgeGapTopicInputs.invalid();
        }
        var result = classifications.classify(parsedGapId,
                KnowledgeGapTopicInput.classification(request.getInputStream()), exactRequestId);
        return ok(result);
    }

    private static <T> ResponseEntity<R<T>> ok(T value) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(R.ok(value));
    }
}
