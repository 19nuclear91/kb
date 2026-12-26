package com.zhishiku.kb.app.auth.service;

import com.zhishiku.kb.app.auth.mapper.IdentityDepartmentMapper;
import com.zhishiku.kb.app.auth.model.IdentityAuditRecord;
import com.zhishiku.kb.app.auth.model.IdentityRecord;
import com.zhishiku.kb.app.auth.model.EmergencyIdentityFact;
import com.zhishiku.kb.app.auth.model.RoleBindingDeadlineResult;
import com.zhishiku.kb.app.auth.model.RoleRecord;
import com.zhishiku.kb.app.auth.model.UserRoleBindingSummary;
import com.zhishiku.kb.app.auth.model.UserRolePermission;
import com.zhishiku.kb.app.auth.web.dto.RoleBindingDeadlineRequest;
import com.zhishiku.kb.app.auth.service.ManagementInvariant;
import com.zhishiku.kb.app.auth.model.Permission;
import com.zhishiku.kb.common.security.IdentityException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.List;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 角色分配与解除（任务 4.3）：分配、重复分配、解除、解除未绑定、重放五个分支，
 * 另加"分配不存在的角色"这一 spec 场景（取值错误）。
 *
 * <p>全部用 stub mapper，不连库。角色资格"下一次请求即生效"由无缓存的
 * 服务端读取保证（{@code SaTokenRoleProvider} 每次请求查库），不在这里断言。
 */
class IdentityServiceRoleTest {

    private static final long USER_ID = 7L;
    private static final long ROLE_ID = 2L;
    private static final long ACTOR = 1L;
    private static final Instant NOW = Instant.parse("2027-01-10T12:00:00Z");

    private IdentityDepartmentMapper mapper;
    private IdentityAuditService audit;
    private IdentityService service;

    @BeforeEach
    void setUp() {
        mapper = mock(IdentityDepartmentMapper.class);
        when(mapper.findEnabledManagementPermissions()).thenReturn(List.of(
                new UserRolePermission(999L, 999L, "identity:role:assign"),
                new UserRolePermission(999L, 999L, "identity:role:write")));
        when(mapper.databaseTime()).thenReturn(NOW);
        audit = mock(IdentityAuditService.class);
        service = new IdentityService(mapper, null, audit);
    }

    @Test
    @DisplayName("分配角色：写入绑定，审计含操作者、目标与角色标识")
    void assignCreatesBindingAndAuditsRoleIdentity() {
        when(mapper.findIdentity(USER_ID)).thenReturn(user());
        when(mapper.findRoleById(ROLE_ID)).thenReturn(role());
        when(mapper.insertUserRole(USER_ID, ROLE_ID)).thenReturn(1);

        service.assignRole(USER_ID, ROLE_ID, ACTOR, "req-1");

        verify(mapper).insertUserRole(USER_ID, ROLE_ID);
        ArgumentCaptor<String> after = ArgumentCaptor.forClass(String.class);
        verify(audit).success(eq(AuditScope.USER_ROLE_ASSIGN), eq("req-1"), eq(ACTOR),
                eq(USER_ID), eq("assign_role"), eq("{}"), after.capture());
        assertThat(after.getValue()).contains("\"roleId\":2", "\"created\":true");
    }

    @Test
    @DisplayName("重复分配：幂等成功，审计标记本次未新建绑定")
    void duplicateAssignIsIdempotentSuccess() {
        when(mapper.findIdentity(USER_ID)).thenReturn(user());
        when(mapper.findRoleById(ROLE_ID)).thenReturn(role());
        when(mapper.insertUserRole(USER_ID, ROLE_ID)).thenReturn(0);

        service.assignRole(USER_ID, ROLE_ID, ACTOR, "req-2");

        ArgumentCaptor<String> after = ArgumentCaptor.forClass(String.class);
        verify(audit).success(eq(AuditScope.USER_ROLE_ASSIGN), eq("req-2"), eq(ACTOR),
                eq(USER_ID), eq("assign_role"), eq("{}"), after.capture());
        assertThat(after.getValue())
                .as("重复分配不是错误，但审计要能区分它没有改变任何状态")
                .contains("\"created\":false");
    }

    @Test
    @DisplayName("分配不存在的角色：取值错误，不写绑定也不写审计")
    void assignUnknownRoleIsRejected() {
        when(mapper.findIdentity(USER_ID)).thenReturn(user());
        when(mapper.findRoleById(ROLE_ID)).thenReturn(null);

        assertThatThrownBy(() -> service.assignRole(USER_ID, ROLE_ID, ACTOR, "req-3"))
                .isInstanceOf(IdentityException.class)
                .satisfies(e -> assertThat(((IdentityException) e).httpStatus()).isEqualTo(400))
                .hasMessageContaining("不存在");

        verify(mapper, never()).insertUserRole(anyLong(), anyLong());
        verify(audit, never()).success(any(), anyString(), any(), any(), anyString(),
                anyString(), anyString());
    }

    @Test
    @DisplayName("解除角色：删除绑定并写审计")
    void revokeDeletesBindingAndAudits() {
        when(mapper.findIdentity(USER_ID)).thenReturn(user());
        when(mapper.deleteUserRole(USER_ID, ROLE_ID)).thenReturn(1);

        service.revokeRole(USER_ID, ROLE_ID, ACTOR, "req-4");

        verify(mapper).deleteUserRole(USER_ID, ROLE_ID);
        ArgumentCaptor<String> before = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<String> after = ArgumentCaptor.forClass(String.class);
        verify(audit).success(eq(AuditScope.USER_ROLE_REVOKE), eq("req-4"), eq(ACTOR),
                eq(USER_ID), eq("revoke_role"), before.capture(), after.capture());
        assertThat(before.getValue()).contains("\"bound\":true");
        assertThat(after.getValue()).contains("\"bound\":false");
    }

    @Test
    @DisplayName("解除管理角色绑定：按 grant_id 追加撤销复核事件")
    void revokingManagementRoleBindingAppendsImmutableReviewEvent() {
        OffsetDateTime reviewDue = at(NOW.plusSeconds(180L * 86400));
        when(mapper.findIdentity(USER_ID)).thenReturn(user());
        when(mapper.lockUserRoleBinding(USER_ID, ROLE_ID, Permission.managementReviewCodes(), 30))
                .thenReturn(binding(706L, 3L, null, reviewDue, null, true, "PENDING"));
        when(mapper.deleteUserRole(USER_ID, ROLE_ID)).thenReturn(1);
        when(mapper.appendUserRoleReviewEvent(706L, 3L, ACTOR, AuditScope.USER_ROLE_REVOKE.name(),
                "review-role-revoke", "REVOKED", null, null, reviewDue, null)).thenReturn(1);

        service.revokeRole(USER_ID, ROLE_ID, ACTOR, "review-role-revoke");

        verify(mapper).appendUserRoleReviewEvent(706L, 3L, ACTOR, AuditScope.USER_ROLE_REVOKE.name(),
                "review-role-revoke", "REVOKED", null, null, reviewDue, null);
        ArgumentCaptor<String> beforeState = ArgumentCaptor.forClass(String.class);
        verify(audit).success(eq(AuditScope.USER_ROLE_REVOKE), eq("review-role-revoke"), eq(ACTOR),
                eq(USER_ID), eq("revoke_role"), beforeState.capture(), anyString());
        assertThat(beforeState.getValue()).contains("\"grantId\":706", "\"reviewDueAt\"");
    }

    @Test
    @DisplayName("退出管理复核范围的历史绑定仍记录撤销事实")
    void revokingBindingAfterRoleLeavesReviewScopeKeepsReviewHistory() {
        OffsetDateTime reviewDue = at(NOW.plusSeconds(180L * 86400));
        var outOfScope = new UserRoleBindingSummary(ROLE_ID, "ROLE_EDITOR", "编辑", false,
                707L, null, reviewDue, null, 4L, null, null);
        when(mapper.findIdentity(USER_ID)).thenReturn(user());
        when(mapper.lockUserRoleBinding(USER_ID, ROLE_ID, Permission.managementReviewCodes(), 30))
                .thenReturn(outOfScope);
        when(mapper.hasUserRoleReviewHistory(707L)).thenReturn(true);
        when(mapper.deleteUserRole(USER_ID, ROLE_ID)).thenReturn(1);
        when(mapper.appendUserRoleReviewEvent(707L, 4L, ACTOR, AuditScope.USER_ROLE_REVOKE.name(),
                "historical-role-revoke", "REVOKED", null, null, reviewDue, null)).thenReturn(1);

        service.revokeRole(USER_ID, ROLE_ID, ACTOR, "historical-role-revoke");

        verify(mapper).hasUserRoleReviewHistory(707L);
        verify(mapper).appendUserRoleReviewEvent(707L, 4L, ACTOR, AuditScope.USER_ROLE_REVOKE.name(),
                "historical-role-revoke", "REVOKED", null, null, reviewDue, null);
    }

    @Test
    @DisplayName("解除未绑定的角色：404，不写审计")
    void revokeUnboundRoleReturnsNotFound() {
        when(mapper.findIdentity(USER_ID)).thenReturn(user());
        when(mapper.deleteUserRole(USER_ID, ROLE_ID)).thenReturn(0);

        assertThatThrownBy(() -> service.revokeRole(USER_ID, ROLE_ID, ACTOR, "req-5"))
                .isInstanceOf(IdentityException.class)
                .satisfies(e -> assertThat(((IdentityException) e).httpStatus()).isEqualTo(404))
                .hasMessageContaining("未绑定");

        verify(audit, never()).success(any(), anyString(), any(), any(), anyString(),
                anyString(), anyString());
    }

    @Test
    @DisplayName("同一请求标识重放：不再触碰绑定，也不再写审计")
    void replayedRequestsDoNotTouchBindings() {
        when(audit.existing(AuditScope.USER_ROLE_ASSIGN, "req-6"))
                .thenReturn(auditEvent(AuditScope.USER_ROLE_ASSIGN, "req-6"));
        when(audit.existing(AuditScope.USER_ROLE_REVOKE, "req-6"))
                .thenReturn(auditEvent(AuditScope.USER_ROLE_REVOKE, "req-6"));

        service.assignRole(USER_ID, ROLE_ID, ACTOR, "req-6");
        service.revokeRole(USER_ID, ROLE_ID, ACTOR, "req-6");

        verify(mapper, never()).insertUserRole(anyLong(), anyLong());
        verify(mapper, never()).deleteUserRole(anyLong(), anyLong());
        verify(audit, never()).success(any(), anyString(), any(), any(), anyString(),
                anyString(), anyString());
    }

    @Test
    @DisplayName("管理角色限时分配：写入期限复核事实并用 grant_id 追加不可变事件")
    void limitedManagementRoleGrantStoresReviewFactsAndEvent() {
        OffsetDateTime expiry = at(NOW.plusSeconds(150L * 86400));
        OffsetDateTime reviewDue = at(NOW.plusSeconds(90L * 86400));
        UserRoleBindingSummary saved = binding(701L, 1L, expiry, reviewDue, null, true, "PENDING");
        when(mapper.findIdentity(USER_ID)).thenReturn(user());
        when(mapper.findRoleById(ROLE_ID)).thenReturn(role());
        when(mapper.hasManagementReviewScope(ROLE_ID, Permission.managementReviewCodes())).thenReturn(true);
        when(mapper.lockUserRoleBinding(USER_ID, ROLE_ID, Permission.managementReviewCodes(), 30))
                .thenReturn(null, saved);
        when(mapper.grantUserRoleVersioned(USER_ID, ROLE_ID, expiry, 90)).thenReturn(1);
        when(mapper.appendUserRoleReviewEvent(701L, 1L, ACTOR, AuditScope.USER_ROLE_ASSIGN.name(),
                "role-limited", "GRANTED", null, expiry, null, reviewDue)).thenReturn(1);

        service.assignRole(USER_ID, ROLE_ID, expiry, 90, ACTOR, "role-limited");

        verify(mapper).grantUserRoleVersioned(USER_ID, ROLE_ID, expiry, 90);
        verify(mapper).appendUserRoleReviewEvent(701L, 1L, ACTOR, AuditScope.USER_ROLE_ASSIGN.name(),
                "role-limited", "GRANTED", null, expiry, null, reviewDue);
        verify(audit).success(eq(AuditScope.USER_ROLE_ASSIGN), eq("role-limited"), eq(ACTOR), eq(USER_ID),
                eq("assign_role"), eq("{}"), org.mockito.ArgumentMatchers.contains("\"grantId\":701"));
    }

    @Test
    @DisplayName("重复分配有效绑定：新的期限请求不静默改期，也不追加授权复核事件")
    void duplicateActiveManagementGrantDoesNotChangeItsDeadline() {
        OffsetDateTime requestedExpiry = at(NOW.plusSeconds(240L * 86400));
        OffsetDateTime originalExpiry = at(NOW.plusSeconds(120L * 86400));
        OffsetDateTime originalReviewDue = at(NOW.plusSeconds(90L * 86400));
        UserRoleBindingSummary existing = binding(702L, 3L, originalExpiry, originalReviewDue, null,
                true, "PENDING");
        when(mapper.findIdentity(USER_ID)).thenReturn(user());
        when(mapper.findRoleById(ROLE_ID)).thenReturn(role());
        when(mapper.hasManagementReviewScope(ROLE_ID, Permission.managementReviewCodes())).thenReturn(true);
        when(mapper.lockUserRoleBinding(USER_ID, ROLE_ID, Permission.managementReviewCodes(), 30))
                .thenReturn(existing, existing);
        when(mapper.grantUserRoleVersioned(USER_ID, ROLE_ID, requestedExpiry, 180)).thenReturn(0);

        service.assignRole(USER_ID, ROLE_ID, requestedExpiry, 180, ACTOR, "role-duplicate");

        verify(mapper, never()).appendUserRoleReviewEvent(anyLong(), anyLong(), anyLong(), anyString(), anyString(),
                anyString(), org.mockito.ArgumentMatchers.nullable(OffsetDateTime.class),
                org.mockito.ArgumentMatchers.nullable(OffsetDateTime.class),
                org.mockito.ArgumentMatchers.nullable(OffsetDateTime.class),
                org.mockito.ArgumentMatchers.nullable(OffsetDateTime.class));
        ArgumentCaptor<String> after = ArgumentCaptor.forClass(String.class);
        verify(audit).success(eq(AuditScope.USER_ROLE_ASSIGN), eq("role-duplicate"), eq(ACTOR), eq(USER_ID),
                eq("assign_role"), eq("{}"), after.capture());
        assertThat(after.getValue()).contains("\"created\":false")
                .contains(originalExpiry.toInstant().toString());
    }

    @Test
    @DisplayName("到期管理角色新意图重授：生成新 grant_id、递增修订并重置复核事实")
    void expiredManagementGrantIsReactivatedAsANewGeneration() {
        OffsetDateTime expired = at(NOW.minusSeconds(10L));
        OffsetDateTime requestedExpiry = at(NOW.plusSeconds(120L * 86400));
        OffsetDateTime originalReviewDue = at(NOW.minusSeconds(2L * 86400));
        OffsetDateTime nextReviewDue = at(NOW.plusSeconds(90L * 86400));
        UserRoleBindingSummary before = binding(703L, 4L, expired, originalReviewDue,
                at(NOW.minusSeconds(3L * 86400)), false, "EXPIRED");
        UserRoleBindingSummary after = binding(704L, 5L, requestedExpiry, nextReviewDue, null,
                true, "PENDING");
        when(mapper.findIdentity(USER_ID)).thenReturn(user());
        when(mapper.findRoleById(ROLE_ID)).thenReturn(role());
        when(mapper.hasManagementReviewScope(ROLE_ID, Permission.managementReviewCodes())).thenReturn(true);
        when(mapper.lockUserRoleBinding(USER_ID, ROLE_ID, Permission.managementReviewCodes(), 30))
                .thenReturn(before, after);
        when(mapper.grantUserRoleVersioned(USER_ID, ROLE_ID, requestedExpiry, 90)).thenReturn(1);
        when(mapper.appendUserRoleReviewEvent(704L, 5L, ACTOR, AuditScope.USER_ROLE_ASSIGN.name(),
                "role-new-intent", "GRANTED", expired, requestedExpiry, originalReviewDue, nextReviewDue)).thenReturn(1);

        service.assignRole(USER_ID, ROLE_ID, requestedExpiry, 90, ACTOR, "role-new-intent");

        verify(mapper).appendUserRoleReviewEvent(704L, 5L, ACTOR, AuditScope.USER_ROLE_ASSIGN.name(),
                "role-new-intent", "GRANTED", expired, requestedExpiry, originalReviewDue, nextReviewDue);
    }

    @Test
    @DisplayName("角色名不决定管理范围：无目录标记的 ROLE_ADMIN 仍按普通绑定处理")
    void roleNameDoesNotEnableManagementDeadlineSemantics() {
        RoleRecord administratorNamedOrdinaryRole = new RoleRecord(ROLE_ID, "ROLE_ADMIN", "普通角色");
        OffsetDateTime expiry = at(NOW.plusSeconds(60L * 86400));
        when(mapper.findIdentity(USER_ID)).thenReturn(user());
        when(mapper.findRoleById(ROLE_ID)).thenReturn(administratorNamedOrdinaryRole);
        when(mapper.hasManagementReviewScope(ROLE_ID, Permission.managementReviewCodes())).thenReturn(false);

        assertThatThrownBy(() -> service.assignRole(USER_ID, ROLE_ID, expiry, 90, ACTOR,
                "ordinary-admin-named-role"))
                .isInstanceOfSatisfying(IdentityException.class,
                        error -> assertThat(error.httpStatus()).isEqualTo(400));

        verify(mapper, never()).grantUserRoleVersioned(anyLong(), anyLong(),
                org.mockito.ArgumentMatchers.nullable(OffsetDateTime.class), org.mockito.ArgumentMatchers.anyInt());
        verify(mapper, never()).appendUserRoleReviewEvent(anyLong(), anyLong(), anyLong(), anyString(), anyString(),
                anyString(), org.mockito.ArgumentMatchers.nullable(OffsetDateTime.class),
                org.mockito.ArgumentMatchers.nullable(OffsetDateTime.class),
                org.mockito.ArgumentMatchers.nullable(OffsetDateTime.class),
                org.mockito.ArgumentMatchers.nullable(OffsetDateTime.class));
        verify(audit, never()).success(any(), anyString(), any(), any(), anyString(), anyString(), anyString());
    }

    @Test
    @DisplayName("普通角色名不影响目录分类，未带期限时仍执行原绑定写入")
    void ordinaryRoleWithoutDeadlineUsesExistingBindingPath() {
        when(mapper.findIdentity(USER_ID)).thenReturn(user());
        when(mapper.findRoleById(ROLE_ID)).thenReturn(new RoleRecord(ROLE_ID, "ROLE_READER", "读取者"));
        when(mapper.hasManagementReviewScope(ROLE_ID, Permission.managementReviewCodes())).thenReturn(false);
        when(mapper.insertUserRole(USER_ID, ROLE_ID)).thenReturn(1);

        service.assignRole(USER_ID, ROLE_ID, null, null, ACTOR, "ordinary-role");

        verify(mapper).insertUserRole(USER_ID, ROLE_ID);
        verify(mapper, never()).grantUserRoleVersioned(anyLong(), anyLong(),
                org.mockito.ArgumentMatchers.nullable(OffsetDateTime.class), org.mockito.ArgumentMatchers.anyInt());
        verify(mapper, never()).appendUserRoleReviewEvent(anyLong(), anyLong(), anyLong(), anyString(), anyString(),
                anyString(), org.mockito.ArgumentMatchers.nullable(OffsetDateTime.class),
                org.mockito.ArgumentMatchers.nullable(OffsetDateTime.class),
                org.mockito.ArgumentMatchers.nullable(OffsetDateTime.class),
                org.mockito.ArgumentMatchers.nullable(OffsetDateTime.class));
    }

    @Test
    @DisplayName("管理角色期限受服务端最大期限和复核周期目录约束")
    void managementGrantValidatesConfiguredExpiryAndReviewCycleLimits() {
        when(mapper.findIdentity(USER_ID)).thenReturn(user());
        when(mapper.findRoleById(ROLE_ID)).thenReturn(role());
        when(mapper.hasManagementReviewScope(ROLE_ID, Permission.managementReviewCodes())).thenReturn(true);

        assertThatThrownBy(() -> service.assignRole(USER_ID, ROLE_ID, at(NOW.plusSeconds(400L * 86400)), 90,
                ACTOR, "role-too-long"))
                .isInstanceOfSatisfying(IdentityException.class,
                        error -> assertThat(error.httpStatus()).isEqualTo(400));
        assertThatThrownBy(() -> service.assignRole(USER_ID, ROLE_ID, at(NOW.plusSeconds(60L * 86400)), 120,
                ACTOR, "role-invalid-cycle"))
                .isInstanceOfSatisfying(IdentityException.class,
                        error -> assertThat(error.httpStatus()).isEqualTo(400));

        verify(mapper, never()).grantUserRoleVersioned(anyLong(), anyLong(),
                org.mockito.ArgumentMatchers.nullable(OffsetDateTime.class), org.mockito.ArgumentMatchers.anyInt());
        verify(audit, never()).success(any(), anyString(), any(), any(), anyString(), anyString(), anyString());
    }

    @Test
    @DisplayName("期限变更按修订更新，保留最近复核记录并将复核日限制在新期限内")
    void roleDeadlineChangePreservesReviewHistory() {
        OffsetDateTime previousReview = at(NOW.minusSeconds(4L * 86400));
        OffsetDateTime beforeReviewDue = at(NOW.plusSeconds(180L * 86400));
        OffsetDateTime expiry = at(NOW.plusSeconds(90L * 86400));
        UserRoleBindingSummary before = binding(705L, 4L, null, beforeReviewDue, previousReview,
                true, "CONFIRMED");
        UserRoleBindingSummary after = binding(705L, 5L, expiry, expiry, previousReview,
                true, "PENDING");
        when(mapper.findIdentity(USER_ID)).thenReturn(user());
        when(mapper.findRoleById(ROLE_ID)).thenReturn(role());
        when(mapper.hasManagementReviewScope(ROLE_ID, Permission.managementReviewCodes())).thenReturn(true);
        when(mapper.lockUserRoleBinding(USER_ID, ROLE_ID, Permission.managementReviewCodes(), 30))
                .thenReturn(before, after);
        when(mapper.changeUserRoleDeadline(USER_ID, ROLE_ID, 4L, expiry)).thenReturn(1);
        when(mapper.appendUserRoleReviewEvent(705L, 5L, ACTOR, AuditScope.USER_ROLE_DEADLINE_CHANGE.name(),
                "role-deadline", "EXPIRY_CHANGED", null, expiry, beforeReviewDue, expiry)).thenReturn(1);

        RoleBindingDeadlineResult result = service.changeRoleDeadline(USER_ID, ROLE_ID,
                new RoleBindingDeadlineRequest(4L, expiry, "role-deadline"), ACTOR, "role-deadline");

        assertThat(result.grantId()).isEqualTo(705L);
        assertThat(result.revision()).isEqualTo(5L);
        assertThat(result.expiresAt()).isEqualTo(expiry);
        assertThat(result.reviewDueAt()).isEqualTo(expiry);
        assertThat(result.lastReviewedAt()).isEqualTo(previousReview);
        verify(mapper).changeUserRoleDeadline(USER_ID, ROLE_ID, 4L, expiry);
        verify(mapper).appendUserRoleReviewEvent(705L, 5L, ACTOR, AuditScope.USER_ROLE_DEADLINE_CHANGE.name(),
                "role-deadline", "EXPIRY_CHANGED", null, expiry, beforeReviewDue, expiry);
    }

    @Test
    @DisplayName("期限变更修订已过期：冲突且不修改绑定")
    void staleDeadlineRevisionIsRejected() {
        UserRoleBindingSummary current = binding(706L, 5L, null, at(NOW.plusSeconds(90L * 86400)), null,
                true, "PENDING");
        when(mapper.findIdentity(USER_ID)).thenReturn(user());
        when(mapper.findRoleById(ROLE_ID)).thenReturn(role());
        when(mapper.hasManagementReviewScope(ROLE_ID, Permission.managementReviewCodes())).thenReturn(true);
        when(mapper.lockUserRoleBinding(USER_ID, ROLE_ID, Permission.managementReviewCodes(), 30)).thenReturn(current);

        assertThatThrownBy(() -> service.changeRoleDeadline(USER_ID, ROLE_ID,
                new RoleBindingDeadlineRequest(4L, at(NOW.plusSeconds(120L * 86400)), "role-stale"),
                ACTOR, "role-stale"))
                .isInstanceOfSatisfying(IdentityException.class,
                        error -> assertThat(error.httpStatus()).isEqualTo(409));

        verify(mapper, never()).changeUserRoleDeadline(anyLong(), anyLong(), anyLong(),
                org.mockito.ArgumentMatchers.nullable(OffsetDateTime.class));
        verify(mapper, never()).appendUserRoleReviewEvent(anyLong(), anyLong(), anyLong(), anyString(), anyString(),
                anyString(), org.mockito.ArgumentMatchers.nullable(OffsetDateTime.class),
                org.mockito.ArgumentMatchers.nullable(OffsetDateTime.class),
                org.mockito.ArgumentMatchers.nullable(OffsetDateTime.class),
                org.mockito.ArgumentMatchers.nullable(OffsetDateTime.class));
    }

    @Test
    @DisplayName("管理角色绑定到期后不能由期限修改恢复")
    void expiredRoleBindingMustBeGrantedAgainWithANewIntent() {
        UserRoleBindingSummary expired = binding(712L, 4L, at(NOW.minusSeconds(1L)),
                at(NOW.minusSeconds(1L)), null, false, "EXPIRED");
        when(mapper.findIdentity(USER_ID)).thenReturn(user());
        when(mapper.findRoleById(ROLE_ID)).thenReturn(role());
        when(mapper.hasManagementReviewScope(ROLE_ID, Permission.managementReviewCodes())).thenReturn(true);
        when(mapper.lockUserRoleBinding(USER_ID, ROLE_ID, Permission.managementReviewCodes(), 30)).thenReturn(expired);

        assertThatThrownBy(() -> service.changeRoleDeadline(USER_ID, ROLE_ID,
                new RoleBindingDeadlineRequest(4L, at(NOW.plusSeconds(90L * 86400)), "role-expired-deadline"),
                ACTOR, "role-expired-deadline"))
                .isInstanceOfSatisfying(IdentityException.class,
                        error -> assertThat(error.httpStatus()).isEqualTo(409));

        verify(mapper, never()).changeUserRoleDeadline(anyLong(), anyLong(), anyLong(),
                org.mockito.ArgumentMatchers.nullable(OffsetDateTime.class));
        verify(mapper, never()).appendUserRoleReviewEvent(anyLong(), anyLong(), anyLong(), anyString(), anyString(),
                anyString(), org.mockito.ArgumentMatchers.nullable(OffsetDateTime.class),
                org.mockito.ArgumentMatchers.nullable(OffsetDateTime.class),
                org.mockito.ArgumentMatchers.nullable(OffsetDateTime.class),
                org.mockito.ArgumentMatchers.nullable(OffsetDateTime.class));
    }

    @Test
    @DisplayName("期限化不能移除最后一套常驻全局管理员")
    void deadlineChangeCannotRemoveLastPermanentGlobalManager() {
        UserRoleBindingSummary current = binding(707L, 1L, null, at(NOW.plusSeconds(90L * 86400)), null,
                true, "PENDING");
        when(mapper.findEnabledManagementPermissions()).thenReturn(List.of(
                new UserRolePermission(USER_ID, ROLE_ID, Permission.IDENTITY_ROLE_ASSIGN.code()),
                new UserRolePermission(USER_ID, ROLE_ID, Permission.IDENTITY_ROLE_WRITE.code())));
        when(mapper.findIdentity(USER_ID)).thenReturn(user());
        when(mapper.findRoleById(ROLE_ID)).thenReturn(role());
        when(mapper.hasManagementReviewScope(ROLE_ID, Permission.managementReviewCodes())).thenReturn(true);
        when(mapper.lockUserRoleBinding(USER_ID, ROLE_ID, Permission.managementReviewCodes(), 30)).thenReturn(current);

        assertThatThrownBy(() -> service.changeRoleDeadline(USER_ID, ROLE_ID,
                new RoleBindingDeadlineRequest(1L, at(NOW.plusSeconds(60L * 86400)), "role-last-admin"),
                ACTOR, "role-last-admin"))
                .isInstanceOfSatisfying(IdentityException.class,
                        error -> assertThat(error.reason()).contains(com.zhishiku.kb.common.security.IdentityConflictReason.LAST_MANAGER_REQUIRED));

        verify(mapper, never()).changeUserRoleDeadline(anyLong(), anyLong(), anyLong(),
                org.mockito.ArgumentMatchers.nullable(OffsetDateTime.class));
    }

    @Test
    @DisplayName("期限化不能移除最后一名启用保护下的本地应急管理员")
    void deadlineChangeCannotRemoveLastPermanentEmergencyManager() {
        UserRoleBindingSummary current = binding(708L, 1L, null, at(NOW.plusSeconds(90L * 86400)), null,
                true, "PENDING");
        when(mapper.findEnabledManagementPermissions()).thenReturn(List.of(
                new UserRolePermission(999L, 999L, Permission.IDENTITY_ROLE_ASSIGN.code()),
                new UserRolePermission(999L, 999L, Permission.IDENTITY_ROLE_WRITE.code())));
        when(mapper.lifecycleProtectionRequired()).thenReturn(true);
        when(mapper.findEmergencyIdentities()).thenReturn(List.of(new EmergencyIdentityFact(USER_ID, 9L,
                "EMERGENCY", true, true, true, true, false, "CLEAR")));
        when(mapper.findEmergencyPermissions()).thenReturn(ManagementInvariant.EMERGENCY_PERMISSIONS.stream()
                .map(permission -> new UserRolePermission(USER_ID, ROLE_ID, permission)).toList());
        when(mapper.findIdentity(USER_ID)).thenReturn(user());
        when(mapper.findRoleById(ROLE_ID)).thenReturn(role());
        when(mapper.hasManagementReviewScope(ROLE_ID, Permission.managementReviewCodes())).thenReturn(true);
        when(mapper.lockUserRoleBinding(USER_ID, ROLE_ID, Permission.managementReviewCodes(), 30)).thenReturn(current);

        assertThatThrownBy(() -> service.changeRoleDeadline(USER_ID, ROLE_ID,
                new RoleBindingDeadlineRequest(1L, at(NOW.plusSeconds(60L * 86400)), "role-last-emergency"),
                ACTOR, "role-last-emergency"))
                .isInstanceOfSatisfying(IdentityException.class,
                        error -> assertThat(error.reason()).contains(com.zhishiku.kb.common.security.IdentityConflictReason.EMERGENCY_MANAGER_REQUIRED));

        verify(mapper, never()).changeUserRoleDeadline(anyLong(), anyLong(), anyLong(),
                org.mockito.ArgumentMatchers.nullable(OffsetDateTime.class));
    }

    @Test
    @DisplayName("两次串行期限化不能同时移除唯一全局管理员保障")
    void serializedDeadlineChangesCannotExpireBothPermanentManagerBindings() {
        long secondUser = 8L;
        long secondRole = 3L;
        UserRoleBindingSummary first = binding(709L, 1L, null, at(NOW.plusSeconds(90L * 86400)), null,
                true, "PENDING");
        UserRoleBindingSummary second = new UserRoleBindingSummary(secondRole, "ROLE_ADMIN", "管理员", true,
                710L, null, at(NOW.plusSeconds(90L * 86400)), null, 1L, true, "PENDING");
        when(mapper.findEnabledManagementPermissions()).thenReturn(List.of(
                        new UserRolePermission(USER_ID, ROLE_ID, Permission.IDENTITY_ROLE_ASSIGN.code()),
                        new UserRolePermission(USER_ID, ROLE_ID, Permission.IDENTITY_ROLE_WRITE.code()),
                        new UserRolePermission(secondUser, secondRole, Permission.IDENTITY_ROLE_ASSIGN.code()),
                        new UserRolePermission(secondUser, secondRole, Permission.IDENTITY_ROLE_WRITE.code())),
                List.of(new UserRolePermission(secondUser, secondRole, Permission.IDENTITY_ROLE_ASSIGN.code()),
                        new UserRolePermission(secondUser, secondRole, Permission.IDENTITY_ROLE_WRITE.code())));
        when(mapper.findIdentity(USER_ID)).thenReturn(user());
        when(mapper.findIdentity(secondUser)).thenReturn(new IdentityRecord(secondUser, "amy", "Amy", 2L,
                (short) 1, true, 0L, null, null));
        when(mapper.findRoleById(ROLE_ID)).thenReturn(role());
        when(mapper.findRoleById(secondRole)).thenReturn(new RoleRecord(secondRole, "ROLE_ADMIN", "管理员"));
        when(mapper.hasManagementReviewScope(ROLE_ID, Permission.managementReviewCodes())).thenReturn(true);
        when(mapper.hasManagementReviewScope(secondRole, Permission.managementReviewCodes())).thenReturn(true);
        when(mapper.lockUserRoleBinding(USER_ID, ROLE_ID, Permission.managementReviewCodes(), 30))
                .thenReturn(first, binding(709L, 2L, at(NOW.plusSeconds(60L * 86400)),
                        at(NOW.plusSeconds(60L * 86400)), null, true, "PENDING"));
        when(mapper.lockUserRoleBinding(secondUser, secondRole, Permission.managementReviewCodes(), 30))
                .thenReturn(second);
        when(mapper.changeUserRoleDeadline(USER_ID, ROLE_ID, 1L, at(NOW.plusSeconds(60L * 86400))))
                .thenReturn(1);
        when(mapper.appendUserRoleReviewEvent(709L, 2L, ACTOR, AuditScope.USER_ROLE_DEADLINE_CHANGE.name(),
                "serialized-first", "EXPIRY_CHANGED", null, at(NOW.plusSeconds(60L * 86400)),
                first.reviewDueAt(), at(NOW.plusSeconds(60L * 86400)))).thenReturn(1);

        service.changeRoleDeadline(USER_ID, ROLE_ID,
                new RoleBindingDeadlineRequest(1L, at(NOW.plusSeconds(60L * 86400)), "serialized-first"),
                ACTOR, "serialized-first");

        assertThatThrownBy(() -> service.changeRoleDeadline(secondUser, secondRole,
                new RoleBindingDeadlineRequest(1L, at(NOW.plusSeconds(60L * 86400)), "serialized-second"),
                ACTOR, "serialized-second"))
                .isInstanceOfSatisfying(IdentityException.class,
                        error -> assertThat(error.reason()).contains(
                                com.zhishiku.kb.common.security.IdentityConflictReason.LAST_MANAGER_REQUIRED));

        verify(mapper, org.mockito.Mockito.times(2)).lockManagement();
        verify(mapper).changeUserRoleDeadline(USER_ID, ROLE_ID, 1L, at(NOW.plusSeconds(60L * 86400)));
        verify(mapper, never()).changeUserRoleDeadline(secondUser, secondRole, 1L,
                at(NOW.plusSeconds(60L * 86400)));
    }

    @Test
    @DisplayName("期限请求标识已绑定其他角色或期限时返回冲突")
    void deadlineReplayRejectsChangedPayload() {
        OffsetDateTime originalExpiry = at(NOW.plusSeconds(120L * 86400));
        var previous = new IdentityAuditRecord(null, null, AuditScope.USER_ROLE_DEADLINE_CHANGE.name(),
                "role-replay", ACTOR, "user", USER_ID, "role-deadline-change", "SUCCESS", "{}",
                "{\"roleId\":2,\"expectedRevision\":3,\"requestedExpiresAt\":\""
                        + originalExpiry.toInstant() + "\",\"grantId\":88,\"revision\":4,"
                        + "\"expiresAt\":\"" + originalExpiry.toInstant() + "\",\"reviewDueAt\":\""
                        + originalExpiry.toInstant() + "\",\"lastReviewedAt\":null,\"active\":true,"
                        + "\"reviewStatus\":\"PENDING\",\"changed\":true}", null, null);
        when(audit.existing(AuditScope.USER_ROLE_DEADLINE_CHANGE, "role-replay")).thenReturn(previous);

        assertThatThrownBy(() -> service.changeRoleDeadline(USER_ID, ROLE_ID,
                new RoleBindingDeadlineRequest(3L, at(NOW.plusSeconds(180L * 86400)), "role-replay"),
                ACTOR, "role-replay"))
                .isInstanceOfSatisfying(IdentityException.class,
                        error -> assertThat(error.httpStatus()).isEqualTo(409));

        verify(mapper, never()).changeUserRoleDeadline(anyLong(), anyLong(), anyLong(),
                org.mockito.ArgumentMatchers.nullable(OffsetDateTime.class));
    }

    @Test
    @DisplayName("角色绑定审计失败时错误向外传播，事务调用方不得报告成功")
    void roleDeadlineAuditFailurePropagatesAfterBusinessWrite() {
        OffsetDateTime expiry = at(NOW.plusSeconds(90L * 86400));
        UserRoleBindingSummary before = binding(711L, 1L, null, at(NOW.plusSeconds(180L * 86400)), null,
                true, "PENDING");
        UserRoleBindingSummary after = binding(711L, 2L, expiry, expiry, null, true, "PENDING");
        when(mapper.findIdentity(USER_ID)).thenReturn(user());
        when(mapper.findRoleById(ROLE_ID)).thenReturn(role());
        when(mapper.hasManagementReviewScope(ROLE_ID, Permission.managementReviewCodes())).thenReturn(true);
        when(mapper.lockUserRoleBinding(USER_ID, ROLE_ID, Permission.managementReviewCodes(), 30))
                .thenReturn(before, after);
        when(mapper.changeUserRoleDeadline(USER_ID, ROLE_ID, 1L, expiry)).thenReturn(1);
        when(mapper.appendUserRoleReviewEvent(711L, 2L, ACTOR, AuditScope.USER_ROLE_DEADLINE_CHANGE.name(),
                "role-audit-failure", "EXPIRY_CHANGED", null, expiry, before.reviewDueAt(), expiry)).thenReturn(1);
        org.mockito.Mockito.doThrow(new IllegalStateException("审计不可用"))
                .when(audit).success(eq(AuditScope.USER_ROLE_DEADLINE_CHANGE), eq("role-audit-failure"), eq(ACTOR),
                        eq(USER_ID), eq("role-deadline-change"), anyString(), anyString());

        assertThatThrownBy(() -> service.changeRoleDeadline(USER_ID, ROLE_ID,
                new RoleBindingDeadlineRequest(1L, expiry, "role-audit-failure"), ACTOR, "role-audit-failure"))
                .isInstanceOf(IllegalStateException.class).hasMessage("审计不可用");

        verify(mapper).changeUserRoleDeadline(USER_ID, ROLE_ID, 1L, expiry);
        verify(audit).success(eq(AuditScope.USER_ROLE_DEADLINE_CHANGE), eq("role-audit-failure"), eq(ACTOR),
                eq(USER_ID), eq("role-deadline-change"), anyString(), anyString());
    }

    private static IdentityRecord user() {
        return new IdentityRecord(USER_ID, "bob", "Bob", 2L, (short) 1, true, 0L, null, null);
    }

    private static RoleRecord role() {
        return new RoleRecord(ROLE_ID, "ROLE_EDITOR", "编辑");
    }

    private static IdentityAuditRecord auditEvent(AuditScope scope, String requestId) {
        return new IdentityAuditRecord(null, null, scope.name(), requestId, ACTOR, "user",
                USER_ID, "assign_role", "SUCCESS", "{}", "{\"roleId\":2,\"created\":true}", null, null);
    }

    private static UserRoleBindingSummary binding(long grantId, long revision, OffsetDateTime expiresAt,
                                                  OffsetDateTime reviewDueAt, OffsetDateTime lastReviewedAt,
                                                  boolean active, String reviewStatus) {
        return new UserRoleBindingSummary(ROLE_ID, "ROLE_EDITOR", "编辑", true, grantId, expiresAt,
                reviewDueAt, lastReviewedAt, revision, active, reviewStatus);
    }

    private static OffsetDateTime at(Instant instant) {
        return OffsetDateTime.ofInstant(instant, ZoneOffset.UTC);
    }
}
