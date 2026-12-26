package com.zhishiku.kb.app.space.web;

import com.zhishiku.kb.app.space.service.DocumentAclService;
import com.zhishiku.kb.app.space.model.DocumentAclDeadlineResult;
import com.zhishiku.kb.app.space.web.dto.SpaceAclGrantRequest;
import com.zhishiku.kb.app.space.web.dto.SpaceAclRevokeRequest;
import com.zhishiku.kb.app.space.web.dto.DocumentAclDeadlineRequest;
import com.zhishiku.kb.common.api.R;
import com.zhishiku.kb.common.security.IdentityException;
import com.zhishiku.kb.common.security.SpaceAclGrantResult;
import com.zhishiku.kb.common.security.SpaceAclSummary;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.enums.ParameterIn;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Positive;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 文档级例外授权接口。
 *
 * <p>鉴权依据是<b>文档当前所属空间</b>的管理资格，不接受请求里声称的空间。
 * 例外只能扩权：它把空间外的个别主体额外放进来，无法用它收紧空间已有的授权。
 */
@RestController
@RequestMapping("/api/admin/documents/{documentId}/acl")
@Tag(name = "文档例外授权", description = "为个别文档额外授予空间外主体访问权；只能扩权")
public class DocumentAclController {

    private final DocumentAclService acls;

    public DocumentAclController(DocumentAclService acls) {
        this.acls = acls;
    }

    @GetMapping
    @Operation(summary = "列出文档例外授权",
            description = "需要文档当前所属空间的 manage。返回直接例外授权的期限、修订、有效状态和复核状态；已过期行仅供当前管理者查看")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "返回文档例外授权最小投影，spaceId 表示文档当前所属空间"),
            @ApiResponse(responseCode = "403", description = "当前用户无权管理文档所属空间"),
            @ApiResponse(responseCode = "404", description = "文档不存在、已删除或当前不可管理")
    })
    /**
     * 列出文档额外授权条目。
     *
     * @param documentId 文档内部 ID；鉴权按文档当前所属空间判定
     * @return 该文档的例外授权列表
     */
    public R<List<SpaceAclSummary>> list(
            @Parameter(name = "documentId", in = ParameterIn.PATH, description = "目标文档正整数 ID", required = true)
            @PathVariable
            @Positive
            long documentId) {
        return R.ok(acls.list(documentId));
    }

    @PostMapping
    @Operation(summary = "授予文档例外授权",
            description = "需要该文档所属空间的 manage。可授予 view、download、edit、comment；"
                    + "comment 只为该文档增加发表评论资格，不隐含 view；review 与 manage 不能用于文档级例外。例外不修改密级，"
                    + "响应会回执因密级而当前不生效的主体数量；可选择期限和复核周期，未到期重复授予不改期，过期重授递增修订")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "返回授予记录的期限、修订及复核状态"),
            @ApiResponse(responseCode = "400", description = "主体、文档例外权限位、期限、复核周期或请求标识无效"),
            @ApiResponse(responseCode = "403", description = "当前用户无权管理文档所属空间"),
            @ApiResponse(responseCode = "404", description = "文档不存在、已删除或当前不可管理"),
            @ApiResponse(responseCode = "409", description = "授权状态变化或请求标识绑定到其他意图")
    })
    /**
     * 为文档所属空间之外的主体增加一条文档级访问例外。
     *
     * @param documentId 文档内部 ID；不会从请求体读取或信任空间 ID
     * @param request 被授权主体、权限位和请求幂等标识
     * @param header 请求头 {@code X-Request-Id}；当请求体未提供标识时作为回退值
     * @return 授权条目、幂等命中标记以及因密级暂时无法生效的主体数量
     */
    public R<SpaceAclGrantResult> grant(
            @Parameter(name = "documentId", in = ParameterIn.PATH, description = "目标文档正整数 ID", required = true)
            @PathVariable
            @Positive
            long documentId,
            @io.swagger.v3.oas.annotations.parameters.RequestBody(description = "主体、文档例外权限位、可选到期时刻和复核周期", required = true)
            @Valid
            @RequestBody
            SpaceAclGrantRequest request,
            @Parameter(name = "X-Request-Id", in = ParameterIn.HEADER, description = "授权意图幂等标识；可由请求体 requestId 提供", required = false)
            @RequestHeader(value = "X-Request-Id", required = false)
            String header) {
        return R.ok(acls.grant(documentId, request.principalType(), request.principalId(),
                request.permission(), request.expiresAt(), request.reviewCycleDays(), null,
                requestId(request.requestId(), header)));
    }

    @PutMapping("/deadline")
    @Operation(summary = "修改文档例外期限", description = "按文档当前所属空间管理资格，显式修改一条 view、download、edit 或 comment 例外的到期时刻；要求当前 revision。最近复核时间不清空，缩短期限时复核日期最多截断到新到期日。已到期例外须以新授予意图恢复。")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "返回期限修改后的授权投影和幂等状态"),
            @ApiResponse(responseCode = "400", description = "期限、文档例外权限位、主体或请求标识无效"),
            @ApiResponse(responseCode = "403", description = "当前用户无权管理文档所属空间"),
            @ApiResponse(responseCode = "404", description = "文档或例外授权不存在、已删除或当前不可管理"),
            @ApiResponse(responseCode = "409", description = "授权修订冲突、授权已到期或请求标识绑定到其他意图")
    })
    public R<DocumentAclDeadlineResult> changeDeadline(
            @Parameter(name = "documentId", in = ParameterIn.PATH, description = "目标文档正整数 ID", required = true)
            @PathVariable
            @Positive
            long documentId,
            @io.swagger.v3.oas.annotations.parameters.RequestBody(description = "期限变更的主体、文档例外权限位、期望修订和到期时刻", required = true)
            @Valid
            @RequestBody
            DocumentAclDeadlineRequest request,
            @Parameter(name = "X-Request-Id", in = ParameterIn.HEADER, description = "期限变更幂等标识；可由请求体 requestId 提供", required = false)
            @RequestHeader(value = "X-Request-Id", required = false)
            String header) {
        return R.ok(acls.changeDeadline(documentId, request, requestId(request.requestId(), header)));
    }

    @DeleteMapping
    @Operation(summary = "撤销文档例外授权",
            description = "需要该文档所属空间的 manage。撤销不存在的例外是幂等的，但仍留下审计事件")
    /**
     * 撤销一条文档级例外授权。
     *
     * @param documentId 文档内部 ID
     * @param request 被撤销主体、权限位和请求幂等标识
     * @param header 请求头 {@code X-Request-Id}；当请求体未提供标识时作为回退值
     * @return 空成功响应；目标授权不存在时仍按幂等成功处理
     */
    public R<Void> revoke(@PathVariable @Positive long documentId,
                          @Valid @RequestBody SpaceAclRevokeRequest request,
                          @RequestHeader(value = "X-Request-Id", required = false) String header) {
        acls.revoke(documentId, request.principalType(), request.principalId(), request.permission(),
                null, requestId(request.requestId(), header));
        return R.ok();
    }

    private static String requestId(String body, String header) {
        String value = body == null || body.isBlank() ? header : body;
        if (value == null || value.isBlank()) {
            throw IdentityException.badRequest("缺少请求标识 requestId");
        }
        return value;
    }
}
