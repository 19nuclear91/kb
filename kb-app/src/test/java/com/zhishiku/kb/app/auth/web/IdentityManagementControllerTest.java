package com.zhishiku.kb.app.auth.web;

import com.zhishiku.kb.app.auth.model.Permission;
import com.zhishiku.kb.app.auth.model.RoleBindingDeadlineResult;
import com.zhishiku.kb.app.auth.service.DepartmentService;
import com.zhishiku.kb.app.auth.service.IdentityAuditService;
import com.zhishiku.kb.app.auth.service.IdentityManagementAuthorizer;
import com.zhishiku.kb.app.auth.service.IdentityService;
import com.zhishiku.kb.app.config.GlobalExceptionHandler;
import com.zhishiku.kb.common.security.IdentityConflictReason;
import com.zhishiku.kb.common.security.IdentityException;
import com.zhishiku.kb.common.security.RoleSummary;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentMatchers;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.http.MediaType;
import org.springframework.validation.beanvalidation.LocalValidatorFactoryBean;

import java.util.List;
import java.time.OffsetDateTime;

import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class IdentityManagementControllerTest {

    private static final long ACTOR = 1L;

    @Test
    void unauthorizedReadDoesNotProbeResourceOrAudit() throws Exception {
        IdentityService identities = mock(IdentityService.class);
        DepartmentService departments = mock(DepartmentService.class);
        IdentityAuditService audits = mock(IdentityAuditService.class);
        IdentityManagementAuthorizer authorizer = mock(IdentityManagementAuthorizer.class);
        doThrow(IdentityException.forbidden("无权执行身份管理操作"))
                .when(authorizer).require(ArgumentMatchers.any(Permission.class));
        IdentityManagementController controller = new IdentityManagementController(
                identities, departments, audits, authorizer);
        LocalValidatorFactoryBean validator = new LocalValidatorFactoryBean();
        validator.afterPropertiesSet();
        MockMvc mvc = MockMvcBuilders.standaloneSetup(controller)
                .setValidator(validator)
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();

        mvc.perform(get("/api/admin/identity/users/7"))
                .andExpect(status().isForbidden());
        verify(identities, never()).get(7L);
        verify(audits, never()).list(ArgumentMatchers.any(),
                ArgumentMatchers.any(), ArgumentMatchers.any(),
                ArgumentMatchers.any());
    }

    @Test
    @DisplayName("角色目录：返回服务端角色表的 id、code、name")
    void roleCatalogReturnsServerSideRoles() throws Exception {
        IdentityService identities = mock(IdentityService.class);
        IdentityManagementAuthorizer authorizer = mock(IdentityManagementAuthorizer.class);
        when(authorizer.require(ArgumentMatchers.any(Permission.class))).thenReturn(ACTOR);
        when(identities.listRoles()).thenReturn(List.of(
                new RoleSummary(1L, "ROLE_ADMIN", "全局管理员"),
                new RoleSummary(2L, "ROLE_EDITOR", "编辑")));
        MockMvc mvc = mvc(identities, authorizer);

        mvc.perform(get("/api/admin/identity/roles"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(2))
                .andExpect(jsonPath("$.data[0].roleId").value(1))
                .andExpect(jsonPath("$.data[0].code").value("ROLE_ADMIN"))
                .andExpect(jsonPath("$.data[0].name").value("全局管理员"))
                .andExpect(jsonPath("$.data[1].code").value("ROLE_EDITOR"));
    }

    @Test
    @DisplayName("角色目录：无资格操作者返回 403，且不读取目录")
    void roleCatalogIsForbiddenWithoutManagerQualification() throws Exception {
        IdentityService identities = mock(IdentityService.class);
        IdentityManagementAuthorizer authorizer = mock(IdentityManagementAuthorizer.class);
        doThrow(IdentityException.forbidden("无权执行身份管理操作"))
                .when(authorizer).require(ArgumentMatchers.any(Permission.class));
        MockMvc mvc = mvc(identities, authorizer);

        mvc.perform(get("/api/admin/identity/roles"))
                .andExpect(status().isForbidden());

        verify(identities, never()).listRoles();
    }

    @Test
    @DisplayName("管理角色期限：要求角色分配资格并传递修订、期限和幂等标识")
    void roleDeadlineWriteUsesExplicitRequestBinding() throws Exception {
        IdentityService identities = mock(IdentityService.class);
        IdentityManagementAuthorizer authorizer = mock(IdentityManagementAuthorizer.class);
        OffsetDateTime expiry = OffsetDateTime.parse("2027-03-01T12:00:00Z");
        when(authorizer.require(Permission.IDENTITY_ROLE_ASSIGN)).thenReturn(ACTOR);
        when(identities.changeRoleDeadline(org.mockito.ArgumentMatchers.eq(7L),
                org.mockito.ArgumentMatchers.eq(2L), org.mockito.ArgumentMatchers.any(),
                org.mockito.ArgumentMatchers.eq(ACTOR), org.mockito.ArgumentMatchers.eq("role-deadline")))
                .thenReturn(new RoleBindingDeadlineResult(7L, 2L, 701L, 5L, expiry, expiry, null,
                        true, "PENDING", true, false));
        MockMvc mvc = MockMvcBuilders.standaloneSetup(new RoleBindingDeadlineController(identities, authorizer))
                .setValidator(validator()).setControllerAdvice(new GlobalExceptionHandler()).build();

        mvc.perform(put("/api/admin/identity/users/7/roles/2/deadline")
                        .header("X-Request-Id", "role-deadline")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"expectedRevision\":4,\"expiresAt\":\"2027-03-01T12:00:00Z\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.grantId").value(701))
                .andExpect(jsonPath("$.data.revision").value(5))
                .andExpect(jsonPath("$.data.expiresAt").exists());
        verify(identities).changeRoleDeadline(org.mockito.ArgumentMatchers.eq(7L),
                org.mockito.ArgumentMatchers.eq(2L), org.mockito.ArgumentMatchers.any(),
                org.mockito.ArgumentMatchers.eq(ACTOR), org.mockito.ArgumentMatchers.eq("role-deadline"));
    }

    @Test
    @DisplayName("期限变更修订必须为正数")
    void roleDeadlineRejectsInvalidRevisionBeforeServiceCall() throws Exception {
        IdentityService identities = mock(IdentityService.class);
        IdentityManagementAuthorizer authorizer = mock(IdentityManagementAuthorizer.class);
        when(authorizer.require(Permission.IDENTITY_ROLE_ASSIGN)).thenReturn(ACTOR);
        MockMvc mvc = MockMvcBuilders.standaloneSetup(new RoleBindingDeadlineController(identities, authorizer))
                .setValidator(validator()).setControllerAdvice(new GlobalExceptionHandler()).build();

        mvc.perform(put("/api/admin/identity/users/7/roles/2/deadline")
                        .header("X-Request-Id", "role-deadline-invalid")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"expectedRevision\":0,\"expiresAt\":null}"))
                .andExpect(status().isBadRequest());

        verify(identities, never()).changeRoleDeadline(org.mockito.ArgumentMatchers.anyLong(),
                org.mockito.ArgumentMatchers.anyLong(), org.mockito.ArgumentMatchers.any(),
                org.mockito.ArgumentMatchers.anyLong(), org.mockito.ArgumentMatchers.anyString());
    }

    @Test
    @DisplayName("管理角色期限新入口不暴露到旧身份 API 别名")
    void roleDeadlineIsNotRegisteredOnLegacyAlias() throws Exception {
        IdentityService identities = mock(IdentityService.class);
        IdentityManagementAuthorizer authorizer = mock(IdentityManagementAuthorizer.class);
        when(authorizer.require(Permission.IDENTITY_ROLE_ASSIGN)).thenReturn(ACTOR);
        MockMvc mvc = MockMvcBuilders.standaloneSetup(new RoleBindingDeadlineController(identities, authorizer))
                .setValidator(validator()).setControllerAdvice(new GlobalExceptionHandler()).build();

        mvc.perform(put("/api/identity/users/7/roles/2/deadline")
                        .header("X-Request-Id", "role-alias")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"expectedRevision\":1,\"expiresAt\":null}"))
                .andExpect(status().isNotFound());

        verify(identities, never()).changeRoleDeadline(org.mockito.ArgumentMatchers.anyLong(),
                org.mockito.ArgumentMatchers.anyLong(), org.mockito.ArgumentMatchers.any(),
                org.mockito.ArgumentMatchers.anyLong(), org.mockito.ArgumentMatchers.anyString());
    }

    @Test
    @DisplayName("期限入口的拒绝原因使用身份管理固定投影")
    void roleDeadlineFailuresUseFixedFeedbackProjection() throws Exception {
        IdentityService identities = mock(IdentityService.class);
        IdentityManagementAuthorizer authorizer = mock(IdentityManagementAuthorizer.class);
        when(authorizer.require(Permission.IDENTITY_ROLE_ASSIGN)).thenReturn(ACTOR);
        when(identities.changeRoleDeadline(org.mockito.ArgumentMatchers.eq(7L),
                org.mockito.ArgumentMatchers.eq(2L), org.mockito.ArgumentMatchers.any(),
                org.mockito.ArgumentMatchers.eq(ACTOR), org.mockito.ArgumentMatchers.eq("role-last-manager")))
                .thenThrow(IdentityException.conflict(IdentityConflictReason.LAST_MANAGER_REQUIRED, "敏感详情"));
        GlobalExceptionHandler fallback = new GlobalExceptionHandler();
        MockMvc mvc = MockMvcBuilders.standaloneSetup(new RoleBindingDeadlineController(identities, authorizer))
                .setValidator(validator())
                .setControllerAdvice(fallback, new IdentityManagementFeedbackAdvice(fallback)).build();

        mvc.perform(put("/api/admin/identity/users/7/roles/2/deadline")
                        .header("X-Request-Id", "role-last-manager")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"expectedRevision\":1,\"expiresAt\":\"2027-03-01T12:00:00Z\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.reasonCode").value("LAST_MANAGER_REQUIRED"))
                .andExpect(jsonPath("$.message").value("该操作会使系统失去最后一名合格管理员。"));
    }

    private static MockMvc mvc(IdentityService identities, IdentityManagementAuthorizer authorizer) {
        IdentityManagementController controller = new IdentityManagementController(
                identities, mock(DepartmentService.class), mock(IdentityAuditService.class), authorizer);
        LocalValidatorFactoryBean validator = new LocalValidatorFactoryBean();
        validator.afterPropertiesSet();
        return MockMvcBuilders.standaloneSetup(controller)
                .setValidator(validator)
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();
    }

    private static LocalValidatorFactoryBean validator() {
        LocalValidatorFactoryBean validator = new LocalValidatorFactoryBean();
        validator.afterPropertiesSet();
        return validator;
    }
}
