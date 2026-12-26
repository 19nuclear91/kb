package com.zhishiku.kb.app.auth.web;

import com.zhishiku.kb.app.auth.model.AuthorizationReviewItem;
import com.zhishiku.kb.app.auth.model.AuthorizationReviewCommandRequest;
import com.zhishiku.kb.app.auth.model.AuthorizationReviewCommandResult;
import com.zhishiku.kb.app.auth.service.AuthorizationReviewCommandService;
import com.zhishiku.kb.app.auth.service.AuthorizationReviewQueryService;
import com.zhishiku.kb.app.query.AdminQueryEndpoint;
import com.zhishiku.kb.app.query.QueryPage;
import com.zhishiku.kb.common.api.R;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.enums.ParameterIn;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Positive;
import org.springframework.util.MultiValueMap;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 当前管理范围内的有限授权与周期复核清单。
 */
@AdminQueryEndpoint
@RestController
@Tag(name = "授权复核", description = "当前可管理范围内的空间、文档例外与管理角色绑定复核")
public class AuthorizationReviewController {
    private final AuthorizationReviewQueryService service;
    private final AuthorizationReviewCommandService commands;

    public AuthorizationReviewController(AuthorizationReviewQueryService service,
                                         AuthorizationReviewCommandService commands) {
        this.service = service;
        this.commands = commands;
    }

    @GetMapping("/api/admin/authorization-reviews")
    @Operation(summary = "分页读取授权复核清单", description = """
            需要 authorization:review:read。每页重新核验当前资源管理范围；管理角色绑定还需 identity:role:read。\
            type 可筛选 SPACE_ACL、DOCUMENT_ACL 或 USER_ROLE，省略时读取当前有资格的类别；status 可筛选\
            PENDING、UPCOMING_REVIEW、REVIEW_DUE、CONFIRMED、NOT_EVALUATED、EXPIRED 或 REVOKED。响应不返回总数、资源名称、\
            主体名称或角色成员。授权有效状态与复核状态分开返回，复核逾期不自动撤销访问。""")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "当前资格范围内的最小授权复核分页；不包含全局总数"),
            @ApiResponse(responseCode = "400", description = "类别、状态、分页参数或游标无效"),
            @ApiResponse(responseCode = "401", description = "登录状态无效或已过期"),
            @ApiResponse(responseCode = "403", description = "缺少授权复核读取资格，或查询角色绑定时缺少 identity:role:read"),
            @ApiResponse(responseCode = "503", description = "授权事实、数据库时间或管理范围查询不可用")
    })
    @Parameter(name = "type", in = ParameterIn.QUERY,
            description = "可选类别：SPACE_ACL、DOCUMENT_ACL、USER_ROLE；省略时返回当前有资格类别")
    @Parameter(name = "status", in = ParameterIn.QUERY,
            description = "可选状态：PENDING、UPCOMING_REVIEW、REVIEW_DUE、CONFIRMED、NOT_EVALUATED、EXPIRED、REVOKED")
    @Parameter(name = "limit", in = ParameterIn.QUERY, description = "默认 20，范围 1–100")
    @Parameter(name = "cursor", in = ParameterIn.QUERY, description = "绑定身份、当前管理范围及筛选条件的稳定续页游标")
    public R<QueryPage<AuthorizationReviewItem>> list(
            @Parameter(hidden = true)
            @RequestParam
            MultiValueMap<String, String> parameters) {
        return R.ok(service.list(parameters));
    }

    @PostMapping("/api/admin/authorization-reviews/{authorizationType}/{grantId}/confirm")
    @Operation(summary = "确认授权仍有需要", description = """
            需要 authorization:review:act 和当前授权域管理资格；管理角色绑定另需 identity:role:read、identity:role:assign。\
            确认只更新复核人、复核时间和下次复核日，不延长授权到期时间。reviewCycleDays 省略时采用服务端默认周期；\
            必须携带读取时的修订号和稳定 X-Request-Id，结果未知时使用完全相同的请求标识和载荷重试。""")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "确认回执及更新后的最小授权摘要"),
            @ApiResponse(responseCode = "400", description = "类别、请求标识、复核周期或修订参数无效"),
            @ApiResponse(responseCode = "401", description = "登录状态无效或已过期"),
            @ApiResponse(responseCode = "403", description = "缺少复核决定资格或目标授权域当前资格"),
            @ApiResponse(responseCode = "404", description = "授权不存在、已撤销或当前不可管理"),
            @ApiResponse(responseCode = "409", description = "授权已到期、修订冲突或请求标识已绑定其他意图"),
            @ApiResponse(responseCode = "503", description = "授权事实或数据库不可用")
    })
    public R<AuthorizationReviewCommandResult> confirm(
            @Parameter(name = "authorizationType", in = ParameterIn.PATH,
                    description = "授权类别：SPACE_ACL、DOCUMENT_ACL 或 USER_ROLE", required = true)
            @PathVariable
            String authorizationType,
            @Parameter(name = "grantId", in = ParameterIn.PATH,
                    description = "复核清单返回的稳定授权来源 ID，必须为正整数", required = true)
            @PathVariable
            @Positive
            long grantId,
            @Parameter(name = "X-Request-Id", in = ParameterIn.HEADER,
                    description = "同一确认意图重试时必须保持一致，1–128 个非控制字符", required = true)
            @RequestHeader("X-Request-Id")
            String requestId,
            @io.swagger.v3.oas.annotations.parameters.RequestBody(
                    description = "绑定读取时授权修订号的确认周期请求", required = true)
            @Valid
            @RequestBody
            AuthorizationReviewCommandRequest request
    ) {
        return R.ok(commands.confirm(authorizationType, grantId, request, requestId));
    }

    @PostMapping("/api/admin/authorization-reviews/{authorizationType}/{grantId}/review-cycle")
    @Operation(summary = "变更下次复核周期", description = """
            需要 authorization:review:act 和当前授权域管理资格；管理角色绑定另需 identity:role:read、identity:role:assign。\
            只重设下次复核日并递增修订，不记录为已完成确认，也不修改最近复核时间或授权到期时间。周期仅接受 90、180、365 天；\
            下次复核日受授权到期日约束。必须携带读取时修订号和稳定 X-Request-Id。""")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "复核周期变更回执及更新后的最小授权摘要"),
            @ApiResponse(responseCode = "400", description = "类别、请求标识、复核周期或修订参数无效"),
            @ApiResponse(responseCode = "401", description = "登录状态无效或已过期"),
            @ApiResponse(responseCode = "403", description = "缺少复核决定资格或目标授权域当前资格"),
            @ApiResponse(responseCode = "404", description = "授权不存在、已撤销或当前不可管理"),
            @ApiResponse(responseCode = "409", description = "授权已到期、修订冲突或请求标识已绑定其他意图"),
            @ApiResponse(responseCode = "503", description = "授权事实或数据库不可用")
    })
    public R<AuthorizationReviewCommandResult> changeReviewCycle(
            @Parameter(name = "authorizationType", in = ParameterIn.PATH,
                    description = "授权类别：SPACE_ACL、DOCUMENT_ACL 或 USER_ROLE", required = true)
            @PathVariable
            String authorizationType,
            @Parameter(name = "grantId", in = ParameterIn.PATH,
                    description = "复核清单返回的稳定授权来源 ID，必须为正整数", required = true)
            @PathVariable
            @Positive
            long grantId,
            @Parameter(name = "X-Request-Id", in = ParameterIn.HEADER,
                    description = "同一周期变更意图重试时必须保持一致，1–128 个非控制字符", required = true)
            @RequestHeader("X-Request-Id")
            String requestId,
            @io.swagger.v3.oas.annotations.parameters.RequestBody(
                    description = "绑定读取时授权修订号及 90、180 或 365 天周期的请求", required = true)
            @Valid
            @RequestBody
            AuthorizationReviewCommandRequest request
    ) {
        return R.ok(commands.changeReviewCycle(authorizationType, grantId, request, requestId));
    }

    @PostMapping("/api/admin/authorization-reviews/{authorizationType}/{grantId}/revoke")
    @Operation(summary = "撤销单条授权", description = """
            需要 authorization:review:act 和当前授权域管理资格。撤销空间 manage 还需要 space:grant-manage；\
            撤销管理角色绑定还需要 identity:role:read、identity:role:assign，并保留最后管理员与应急管理员约束。\
            只撤销指定来源，不保证其余 ACL 或角色来源一并失效。必须携带读取时修订号与稳定 X-Request-Id。""")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "授权撤销回执；其他授权来源不受影响"),
            @ApiResponse(responseCode = "400", description = "类别、请求标识、修订参数或撤销载荷无效"),
            @ApiResponse(responseCode = "401", description = "登录状态无效或已过期"),
            @ApiResponse(responseCode = "403", description = "缺少复核决定资格或撤销所需目标域写资格"),
            @ApiResponse(responseCode = "404", description = "授权不存在或当前不可管理"),
            @ApiResponse(responseCode = "409", description = "授权修订冲突、管理保障约束或请求标识冲突"),
            @ApiResponse(responseCode = "503", description = "授权事实、审计或数据库不可用")
    })
    public R<AuthorizationReviewCommandResult> revoke(
            @Parameter(name = "authorizationType", in = ParameterIn.PATH,
                    description = "授权类别：SPACE_ACL、DOCUMENT_ACL 或 USER_ROLE", required = true)
            @PathVariable
            String authorizationType,
            @Parameter(name = "grantId", in = ParameterIn.PATH,
                    description = "复核清单返回的稳定授权来源 ID，必须为正整数", required = true)
            @PathVariable
            @Positive
            long grantId,
            @Parameter(name = "X-Request-Id", in = ParameterIn.HEADER,
                    description = "同一撤销意图重试时必须保持一致，1–128 个非控制字符", required = true)
            @RequestHeader("X-Request-Id")
            String requestId,
            @io.swagger.v3.oas.annotations.parameters.RequestBody(
                    description = "绑定读取时授权修订号；撤销时 reviewCycleDays 必须省略", required = true)
            @Valid
            @RequestBody
            AuthorizationReviewCommandRequest request
    ) {
        return R.ok(commands.revoke(authorizationType, grantId, request, requestId));
    }
}
