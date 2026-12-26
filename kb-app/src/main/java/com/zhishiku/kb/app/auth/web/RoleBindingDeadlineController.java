package com.zhishiku.kb.app.auth.web;

import com.zhishiku.kb.app.auth.model.Permission;
import com.zhishiku.kb.app.auth.model.RoleBindingDeadlineResult;
import com.zhishiku.kb.app.auth.service.IdentityManagementAuthorizer;
import com.zhishiku.kb.app.auth.service.IdentityService;
import com.zhishiku.kb.app.auth.web.dto.RoleBindingDeadlineRequest;
import com.zhishiku.kb.common.api.R;
import com.zhishiku.kb.common.security.IdentityException;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.enums.ParameterIn;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Positive;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 仅注册在新版管理 API 下的管理角色绑定期限写入口。
 */
@RestController
@RequestMapping("/api/admin/identity/users/{userId}/roles/{roleId}")
@Tag(name = "身份与部门管理", description = "管理角色用户绑定期限变更")
public class RoleBindingDeadlineController {
    private final IdentityService identities;
    private final IdentityManagementAuthorizer authorizer;

    public RoleBindingDeadlineController(IdentityService identities, IdentityManagementAuthorizer authorizer) {
        this.identities = identities;
        this.authorizer = authorizer;
    }

    @PutMapping("/deadline")
    @Operation(summary = "修改管理角色绑定期限", description = """
            需要 identity:role:assign。仅服务端权限目录标记的管理角色可修改期限；必须携带当前绑定修订和请求标识。\
            expiresAt 为 null 表示明确改为永久，复核历史保留且复核日期不会晚于新的到期时刻。\
            将最后一套常驻全局管理员或启用中的本地应急管理员绑定改为限时会被拒绝。""")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "期限修改成功，或相同请求标识与载荷的首次回执重放"),
            @ApiResponse(responseCode = "400", description = "请求标识或期限无效"),
            @ApiResponse(responseCode = "403", description = "缺少 identity:role:assign"),
            @ApiResponse(responseCode = "404", description = "目标用户、角色或绑定不存在"),
            @ApiResponse(responseCode = "409", description = "修订冲突，或变更会移除最后常驻管理员保障")
    })
    public R<RoleBindingDeadlineResult> changeRoleDeadline(
            @Parameter(name = "userId", in = ParameterIn.PATH,
                    description = "目标用户内部正整数 ID", required = true)
            @PathVariable
            @Positive
            long userId,
            @Parameter(name = "roleId", in = ParameterIn.PATH,
                    description = "服务端角色内部正整数 ID", required = true)
            @PathVariable
            @Positive
            long roleId,
            @io.swagger.v3.oas.annotations.parameters.RequestBody(
                    description = "当前修订、新到期时刻与请求幂等标识", required = true)
            @Valid
            @RequestBody
            RoleBindingDeadlineRequest request,
            @Parameter(name = "X-Request-Id", in = ParameterIn.HEADER,
                    description = "同一意图重试时保持不变；可由请求体 requestId 代替", required = false)
            @RequestHeader(value = "X-Request-Id", required = false)
            String header) {
        long actor = authorizer.require(Permission.IDENTITY_ROLE_ASSIGN);
        String requestId = request.requestId() == null || request.requestId().isBlank()
                ? header : request.requestId();
        if (requestId == null || requestId.isBlank()) {
            throw IdentityException.badRequest("缺少请求标识 requestId");
        }
        return R.ok(identities.changeRoleDeadline(userId, roleId, request, actor, requestId));
    }
}
