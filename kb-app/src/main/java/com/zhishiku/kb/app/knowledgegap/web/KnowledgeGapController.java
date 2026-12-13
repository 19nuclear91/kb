package com.zhishiku.kb.app.knowledgegap.web;

import com.zhishiku.kb.app.knowledgegap.model.KnowledgeGapRows;
import com.zhishiku.kb.app.knowledgegap.model.KnowledgeGapInputs;
import com.zhishiku.kb.app.knowledgegap.service.KnowledgeGapAccess;
import com.zhishiku.kb.app.knowledgegap.service.KnowledgeGapCreateService;
import com.zhishiku.kb.common.api.R;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.enums.ParameterIn;
import io.swagger.v3.oas.annotations.parameters.RequestBody;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;

import java.io.IOException;

/** 当前会话主动发起的问题单；不接受客户端归属或模型、会话快照。 */
@RestController
@Tag(name = "知识问题单")
public class KnowledgeGapController {
    private final KnowledgeGapAccess access;
    private final KnowledgeGapCreateService creates;

    public KnowledgeGapController(KnowledgeGapAccess access, KnowledgeGapCreateService creates) {
        this.access = access;
        this.creates = creates;
    }

    @PostMapping(value = "/api/knowledge-gaps", consumes = MediaType.APPLICATION_JSON_VALUE)
    @Operation(summary = "主动提交知识问题", description = "需明确分享确认与单值 X-Request-Id；可选绑定当前可读且未归档空间及同空间可读文档。范围不会从页面上下文推断；首次201、匹配重放200")
    @RequestBody(required = true, description = "category、description、source、shareAcknowledged 及可选 spaceId/documentId；documentId 必须和 spaceId 同时提供",
            content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
                    schema = @Schema(implementation = KnowledgeGapInputs.Creation.class)))
    @ApiResponses({
            @ApiResponse(responseCode = "201", description = "首次创建成功，返回不含正文或文档身份的回执",
                    content = @Content(schema = @Schema(implementation = R.class))),
            @ApiResponse(responseCode = "200", description = "相同请求标识和规范化载荷的创建重放",
                    content = @Content(schema = @Schema(implementation = R.class))),
            @ApiResponse(responseCode = "400", description = "严格 JSON、确认或范围字段无效"),
            @ApiResponse(responseCode = "404", description = "绑定空间/文档不存在或当前不可访问"),
            @ApiResponse(responseCode = "409", description = "请求标识冲突或本人未结束问题单达到上限"),
            @ApiResponse(responseCode = "503", description = "身份、权限或持久化依赖暂不可用")
    })
    @Parameter(name = "X-Request-Id", description = "创建请求幂等标识；1至128个非控制Unicode code point，必须且仅能提供一个", in = ParameterIn.HEADER, required = true)
    public ResponseEntity<R<KnowledgeGapRows.Receipt>> create(HttpServletRequest request) throws IOException {
        access.current();
        KnowledgeGapInput.noQuery(request);
        String requestId = KnowledgeGapInput.requestId(request);
        var receipt = creates.create(KnowledgeGapInput.create(request.getInputStream()), requestId);
        return ResponseEntity.status(receipt.replayed() ? HttpStatus.OK : HttpStatus.CREATED)
                .header("Cache-Control", "no-store").body(R.ok(receipt));
    }
}
