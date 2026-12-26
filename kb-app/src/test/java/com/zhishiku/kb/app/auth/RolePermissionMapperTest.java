package com.zhishiku.kb.app.auth;

import com.zhishiku.kb.app.auth.mapper.IdentityDepartmentMapper;
import com.zhishiku.kb.app.auth.mapper.PermissionMapper;
import com.zhishiku.kb.app.auth.mapper.RolePermissionMapper;
import org.apache.ibatis.annotations.Select;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class RolePermissionMapperTest {
    @Test
    void managementLockUsesOneFixedTransactionKeyAndQueryFiltersDisabledUsers() throws Exception {
        var type = IdentityDepartmentMapper.class;
        String lock = String.join(" ", type.getMethod("lockManagement").getAnnotation(Select.class).value());
        assertThat(lock).isEqualTo("SELECT 1 FROM pg_advisory_xact_lock(741306011)").doesNotContain("#{");
        String query = String.join(" ",
                type.getMethod("findEnabledManagementPermissions").getAnnotation(Select.class).value());
        assertThat(query).contains("u.enabled = true", "ur.user_id", "ur.role_id", "sys_role_permission",
                "identity:role:assign", "identity:role:write", "ur.expires_at IS NULL").doesNotContain("ROLE_ADMIN");
        String emergency = String.join(" ",
                type.getMethod("findEmergencyPermissions").getAnnotation(Select.class).value());
        String candidate = String.join(" ",
                type.getMethod("findUserManagementPermissions", long.class).getAnnotation(Select.class).value());
        assertThat(emergency).contains("ur.expires_at IS NULL");
        assertThat(candidate).contains("ur.expires_at IS NULL");
    }

    @Test
    void permissionUnionAndDisabledUserFilterAreAppliedByQuery() throws Exception {
        String sql = String.join(" ", RolePermissionMapper.class
                .getMethod("findUserPermissions", long.class).getAnnotation(Select.class).value());
        assertThat(sql).contains("SELECT DISTINCT rp.permission", "JOIN sys_user_role ur",
                "JOIN sys_role_permission rp", "ur.user_id = u.id", "rp.role_id = ur.role_id",
                "u.id = #{userId}", "u.enabled = true",
                "ur.expires_at IS NULL OR ur.expires_at > statement_timestamp()");
    }

    @Test
    void expiryBoundaryIsStrictAndThePermissionUnionKeepsOtherEffectiveRoles() throws Exception {
        String sql = String.join(" ", RolePermissionMapper.class
                .getMethod("findUserPermissions", long.class).getAnnotation(Select.class).value());
        String controlledTimeSql = sql.replace("statement_timestamp()", "TIMESTAMPTZ '2026-12-26T02:00:00Z'");

        assertThat(sql).contains("SELECT DISTINCT rp.permission", "JOIN sys_user_role ur",
                "ur.expires_at IS NULL OR ur.expires_at > statement_timestamp()");
        assertThat(controlledTimeSql)
                .contains("ur.expires_at > TIMESTAMPTZ '2026-12-26T02:00:00Z'")
                .doesNotContain("ur.expires_at >= TIMESTAMPTZ '2026-12-26T02:00:00Z'");

        String roleIds = String.join(" ", PermissionMapper.class
                .getMethod("findRoleIdsBounded", long.class, int.class).getAnnotation(Select.class).value());
        assertThat(roleIds).contains("expires_at IS NULL OR expires_at > statement_timestamp()");
    }

    @Test
    void managementScopeEntrySetsACappedFirstReviewBaselineAndAdvancesBindingRevision() throws Exception {
        Select update = RolePermissionMapper.class.getMethod("initializeManagementReviewBaseline", long.class,
                        long.class, String.class, String.class)
                .getAnnotation(Select.class);
        String sql = String.join(" ", update.value());

        assertThat(sql).contains("UPDATE sys_user_role", "role_id = #{roleId}",
                "statement_timestamp() + INTERVAL '180 days'", "COALESCE(ur.expires_at",
                "revision = ur.revision + 1",
                "expires_at > statement_timestamp()", "INSERT INTO sys_authorization_review_event",
                "#{actorUserId}", "#{operationScope}", "#{requestId}", "SCOPE_ENTERED",
                "before_review_due_at", "after_review_due_at");
    }
}
