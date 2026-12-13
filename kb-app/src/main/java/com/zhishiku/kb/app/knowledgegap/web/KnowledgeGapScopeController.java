package com.zhishiku.kb.app.knowledgegap.web;

import com.zhishiku.kb.app.knowledgegap.model.KnowledgeGapInputs;
import com.zhishiku.kb.app.knowledgegap.model.KnowledgeGapScopeViews;
import com.zhishiku.kb.app.knowledgegap.service.KnowledgeGapAccess;
import com.zhishiku.kb.app.knowledgegap.service.KnowledgeGapScopeQueryService;
import com.zhishiku.kb.app.query.QueryPage;
import com.zhishiku.kb.app.query.QueryParameters;
import com.zhishiku.kb.common.api.R;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.enums.ParameterIn;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.parameters.RequestBody;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;

import java.io.IOException;

/** 用户问题创建前的空间及同空间文档最小候选读取。 */
@RestController
@Tag(name = "知识问题范围候选", description = "为用户主动创建问题提供当前可读空间及文档选择项")
public class KnowledgeGapScopeController {
    private final KnowledgeGapAccess access;
    private final KnowledgeGapScopeQueryService scopes;

    public KnowledgeGapScopeController(KnowledgeGapAccess access, KnowledgeGapScopeQueryService scopes) {
        this.access = access;
        this.scopes = scopes;
    }

    @PostMapping(value = "/api/knowledge-gaps/scope-spaces", consumes = MediaType.APPLICATION_JSON_VALUE)
    @Operation(summary = "分页查询本人可读空间候选", description = "仅返回当前可读且未归档的空间；不返回全局管理目录或授权明细")
    @RequestBody(required = true, description = "可选 nameQuery、limit、cursor；禁止通过 URL 查询参数传筛选或游标",
            content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
                    schema = @Schema(implementation = KnowledgeGapInputs.Search.class)))
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "当前用户可读且未归档的有界空间候选页",
                    content = @Content(schema = @Schema(implementation = R.class))),
            @ApiResponse(responseCode = "400", description = "严格 JSON、筛选、分页或游标无效"),
            @ApiResponse(responseCode = "401", description = "当前会话无效"),
            @ApiResponse(responseCode = "503", description = "身份、权限或候选查询暂不可用")
    })
    public R<QueryPage<KnowledgeGapScopeViews.SpaceOption>> spaces(HttpServletRequest request) throws IOException {
        var actor = access.current();
        KnowledgeGapInput.noQuery(request);
        return R.ok(scopes.spaces(actor, KnowledgeGapInput.search(request.getInputStream())));
    }

    @PostMapping(value = "/api/knowledge-gaps/scope-spaces/{spaceId}/documents",
            consumes = MediaType.APPLICATION_JSON_VALUE)
    @Operation(summary = "分页查询所选空间内的可读文档候选",
            description = "每次读取重新检查空间 view 和未归档状态；仅返回该空间当前可读文档，不返回版本或正文")
    @Parameter(name = "spaceId", description = "已明确选择的正整数空间 ID，范围为1至Long.MAX_VALUE", in = ParameterIn.PATH, required = true)
    @RequestBody(required = true, description = "可选 nameQuery、limit、cursor；游标绑定当前操作者和所选空间",
            content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
                    schema = @Schema(implementation = KnowledgeGapInputs.Search.class)))
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "所选空间内当前可读文档的有界候选页",
                    content = @Content(schema = @Schema(implementation = R.class))),
            @ApiResponse(responseCode = "400", description = "空间 ID、严格 JSON、筛选、分页或游标无效"),
            @ApiResponse(responseCode = "401", description = "当前会话无效"),
            @ApiResponse(responseCode = "404", description = "空间不存在、已归档或当前不可读"),
            @ApiResponse(responseCode = "503", description = "身份、权限或候选查询暂不可用")
    })
    public R<QueryPage<KnowledgeGapScopeViews.DocumentOption>> documents(
            @PathVariable String spaceId, HttpServletRequest request) throws IOException {
        var actor = access.current();
        long targetSpaceId = QueryParameters.positiveValue(spaceId);
        KnowledgeGapInput.noQuery(request);
        var input = KnowledgeGapInput.search(request.getInputStream());
        return R.ok(scopes.documents(actor, targetSpaceId, input));
    }
}
