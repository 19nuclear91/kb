package com.zhishiku.kb.app.controller.conflict;

import cn.dev33.satoken.stp.StpUtil;
import com.zhishiku.kb.app.domain.req.conflict.ConflictRequests;
import com.zhishiku.kb.app.domain.vo.conflict.ConflictViews;
import com.zhishiku.kb.app.service.impl.conflict.ConflictAdmissionQueries;
import com.zhishiku.kb.app.service.impl.conflict.ConflictCreateService;
import com.zhishiku.kb.common.api.R;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.util.MultiValueMap;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** 个人冲突检查的创建、请求核对及资料候选入口。 */
@RestController
@RequestMapping(path = ConflictAdmissionController.PATH, produces = MediaType.APPLICATION_JSON_VALUE)
@Tag(name = "个人冲突检查", description = "核对当前已发布资料中的数值和期限疑点")
public class ConflictAdmissionController {
    public static final String PATH = "/api/knowledge-conflict-checks";
    public static final int CREATE_BODY_LIMIT_BYTES = 4096;

    private final ConflictCreateService createService;
    private final ConflictAdmissionQueries queries;

    public ConflictAdmissionController(ConflictCreateService createService, ConflictAdmissionQueries queries) {
        this.createService = createService;
        this.queries = queries;
    }

    @PostMapping(consumes = MediaType.APPLICATION_JSON_VALUE)
    @Operation(summary = "受理一次个人冲突检查", description = "逐对固定主文档和每份参考的当前已发布版本及适用期。相同请求与载荷仅返回原检查回执。",
            requestBody = @io.swagger.v3.oas.annotations.parameters.RequestBody(required = true,
                    content = @Content(schema = @Schema(implementation = ConflictRequests.Create.class))))
    @ApiResponse(responseCode = "200", description = "已受理，或返回匹配的原检查回执", useReturnTypeSchema = true)
    @ApiResponse(responseCode = "400", description = "载荷格式、比较范围或引用数量无效")
    @ApiResponse(responseCode = "401", description = "当前会话无效")
    @ApiResponse(responseCode = "403", description = "当前操作资格不足")
    @ApiResponse(responseCode = "404", description = "资源不存在或不可访问")
    @ApiResponse(responseCode = "409", description = "来源已变化或请求不能按原意图重放")
    @ApiResponse(responseCode = "413", description = "创建请求超过 4 KiB")
    @ApiResponse(responseCode = "503", description = "创建功能未启用或依赖暂不可用")
    public ResponseEntity<R<ConflictViews.Accepted>> create(HttpServletRequest request) {
        return privateOk(createService.create(StpUtil.getTokenValue(), ConflictInput.create(request)));
    }

    @GetMapping("/candidates")
    @Operation(summary = "查询可选的当前已发布资料", parameters = {
            @Parameter(name = "role", required = true, description = "MAIN 主文档需要阅读和编辑权限；REFERENCE 参考文档需要阅读权限",
                    schema = @Schema(allowableValues = {"MAIN", "REFERENCE"})),
            @Parameter(name = "keyword", description = "标题关键词，最多 100 个 Unicode 码点"),
            @Parameter(name = "cursor", description = "同一查询返回的续页游标，首屏省略"),
            @Parameter(name = "limit", description = "每页数量，范围 1–100，默认 20",
                    schema = @Schema(type = "integer", minimum = "1", maximum = "100", defaultValue = "20"))
    })
    @ApiResponse(responseCode = "200", description = "跨空间、按当前权限过滤后的候选页", useReturnTypeSchema = true)
    @ApiResponse(responseCode = "400", description = "查询参数重复、无效或游标与原条件不匹配")
    @ApiResponse(responseCode = "401", description = "当前会话无效")
    @ApiResponse(responseCode = "403", description = "当前身份无法执行查询")
    @ApiResponse(responseCode = "503", description = "创建功能未启用或依赖暂不可用")
    public ResponseEntity<R<ConflictViews.CandidatePage>> candidates(
            @Parameter(hidden = true)
            @RequestParam
            MultiValueMap<String, String> parameters) {
        return privateOk(queries.candidates(StpUtil.getTokenValue(), ConflictInput.candidates(parameters)));
    }

    @GetMapping("/candidates/{documentId}/versions/{versionId}")
    @Operation(summary = "重新核对候选中的固定版本",
            description = "仅当该固定版本仍是当前发布版本且当前具备该角色所需授权时返回；MAIN需view/edit，REFERENCE需view，不自动替换新版")
    @ApiResponse(responseCode = "200", description = "当前角色授权下的固定版本及适用期修订", useReturnTypeSchema = true)
    @ApiResponse(responseCode = "400", description = "固定ID或角色参数无效")
    @ApiResponse(responseCode = "401", description = "当前会话无效")
    @ApiResponse(responseCode = "403", description = "当前身份无法执行查询")
    @ApiResponse(responseCode = "404", description = "固定版本已变化或当前不可访问")
    @ApiResponse(responseCode = "503", description = "创建功能未启用或依赖暂不可用")
    public ResponseEntity<R<ConflictViews.Candidate>> fixedCandidate(
            @Parameter(name = "documentId", required = true, description = "候选固定文档正整数ID")
            @PathVariable("documentId")
            String documentId,
            @Parameter(name = "versionId", required = true, description = "候选固定版本正整数ID；不自动改用新版")
            @PathVariable("versionId")
            String versionId,
            @Parameter(name = "role", required = true, description = "MAIN需当前view/edit；REFERENCE需当前view",
                    schema = @Schema(allowableValues = {"MAIN", "REFERENCE"}))
            @RequestParam
            MultiValueMap<String, String> parameters
    ) {
        return privateOk(queries.fixedCandidate(StpUtil.getTokenValue(), ConflictInput.fixedCandidateRole(parameters),
                ConflictInput.id(documentId), ConflictInput.id(versionId)));
    }

    @GetMapping("/commands/{requestId}")
    @Operation(summary = "核对本人原请求的最小回执", description = "只核对命令处理事实，不重放操作，也不返回资料内容。")
    @ApiResponse(responseCode = "200", description = "当前本人可核对的命令回执", useReturnTypeSchema = true)
    @ApiResponse(responseCode = "400", description = "请求标识格式无效")
    @ApiResponse(responseCode = "401", description = "当前会话无效")
    @ApiResponse(responseCode = "403", description = "当前身份无法执行查询")
    @ApiResponse(responseCode = "404", description = "未找到当前本人可核对的回执")
    @ApiResponse(responseCode = "503", description = "核对依赖暂不可用")
    public ResponseEntity<R<ConflictViews.CommandReceipt>> command(
            @Parameter(name = "requestId", required = true, description = "提交原命令时使用的 UUID",
                    schema = @Schema(type = "string", format = "uuid"))
            @PathVariable
            String requestId) {
        return privateOk(queries.command(StpUtil.getTokenValue(), ConflictInput.requestId(requestId)));
    }

    private static <T> ResponseEntity<R<T>> privateOk(T value) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(R.ok(value));
    }
}
