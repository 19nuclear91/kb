package com.zhishiku.kb.app.auth;

import com.zhishiku.kb.app.auth.mapper.IdentityDepartmentMapper;
import com.zhishiku.kb.app.auth.mapper.IdentityQueryMapper;
import com.zhishiku.kb.app.auth.model.Permission;
import com.zhishiku.kb.app.auth.model.UserRoleBindingSummary;
import com.zhishiku.kb.app.support.MapperRowStub;
import org.apache.ibatis.session.Configuration;
import org.junit.jupiter.api.Test;

import java.time.OffsetDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class UserRoleBindingMapperMappingTest {

    @Test
    void managementScopeAndBindingLockUseOnlyDirectoryMarkedPermissionCodes() {
        Configuration configuration = configuration();
        Map<String, Object> parameters = Map.of("roleId", 2L,
                "managementPermissionCodes", Permission.managementReviewCodes());

        var scopeSql = configuration.getMappedStatement(IdentityDepartmentMapper.class.getName()
                + ".hasManagementReviewScope").getBoundSql(parameters).getSql();
        var historySql = configuration.getMappedStatement(IdentityDepartmentMapper.class.getName()
                + ".hasUserRoleReviewHistory").getBoundSql(Map.of("grantId", 71L)).getSql();
        var bindingSql = configuration.getMappedStatement(IdentityDepartmentMapper.class.getName()
                + ".lockUserRoleBinding").getBoundSql(Map.of("userId", 7L, "roleId", 2L,
                "managementPermissionCodes", Permission.managementReviewCodes(), "upcomingWindowDays", 30)).getSql();

        assertThat(scopeSql).contains("sys_role_permission", "permission IN", "role_id = ?");
        assertThat(historySql).contains("sys_authorization_review_event", "source_kind = 'USER_ROLE'",
                "source_grant_id = ?");
        assertThat(bindingSql).contains("management_review_scope", "ur.grant_id", "ur.revision",
                "ur.expires_at > statement_timestamp()", "'EXPIRED'", "FOR UPDATE OF ur");
    }

    @Test
    void grantReactivationAndDeadlineUpdateAreVersionedAndTimeGuarded() {
        Configuration configuration = configuration();
        OffsetDateTime expiresAt = OffsetDateTime.parse("2027-05-01T12:00:00Z");
        Map<String, Object> parameters = Map.of("userId", 7L, "roleId", 2L,
                "expiresAt", expiresAt, "reviewCycleDays", 90);
        var grantSql = configuration.getMappedStatement(IdentityDepartmentMapper.class.getName()
                + ".grantUserRoleVersioned").getBoundSql(parameters).getSql();
        var deadlineParameters = new HashMap<String, Object>();
        deadlineParameters.put("userId", 7L);
        deadlineParameters.put("roleId", 2L);
        deadlineParameters.put("expectedRevision", 4L);
        deadlineParameters.put("expiresAt", expiresAt);
        var deadlineSql = configuration.getMappedStatement(IdentityDepartmentMapper.class.getName()
                + ".changeUserRoleDeadline").getBoundSql(deadlineParameters).getSql();

        assertThat(grantSql).contains("LEAST(statement_timestamp()", "grant_id = DEFAULT",
                "revision = sys_user_role.revision + 1", "sys_user_role.expires_at <= statement_timestamp()",
                "last_reviewed_at = NULL");
        assertThat(deadlineSql).contains("revision = revision + 1", "revision = ?",
                "LEAST(review_due_at", "expires_at > statement_timestamp()");
    }

    @Test
    void userRoleReviewEventUsesStableGrantGenerationAndFixedActionScope() {
        Configuration configuration = configuration();
        var parameters = new HashMap<String, Object>();
        parameters.put("grantId", 71L);
        parameters.put("revision", 2L);
        parameters.put("actorUserId", 1L);
        parameters.put("operationScope", "USER_ROLE_DEADLINE_CHANGE");
        parameters.put("requestId", "role-deadline");
        parameters.put("action", "EXPIRY_CHANGED");
        parameters.put("beforeExpiresAt", null);
        parameters.put("afterExpiresAt", OffsetDateTime.parse("2027-05-01T12:00:00Z"));
        parameters.put("beforeReviewDueAt", OffsetDateTime.parse("2027-06-01T12:00:00Z"));
        parameters.put("afterReviewDueAt", OffsetDateTime.parse("2027-05-01T12:00:00Z"));

        var statement = configuration.getMappedStatement(IdentityDepartmentMapper.class.getName()
                + ".appendUserRoleReviewEvent");
        assertThat(statement.getBoundSql(parameters).getSql()).contains("'USER_ROLE'",
                "sys_authorization_review_event", "source_grant_id", "source_revision", "statement_timestamp()");
        assertThat(configuration.getMappedStatement(IdentityDepartmentMapper.class.getName()
                + ".lockUserRoleBinding").getResultMaps())
                .anySatisfy(resultMap -> assertThat(resultMap.getType()).isEqualTo(UserRoleBindingSummary.class));
        assertThat(configuration.getMappedStatement(IdentityQueryMapper.class.getName() + ".roles").getResultMaps())
                .anySatisfy(resultMap -> assertThat(resultMap.getType()).isEqualTo(UserRoleBindingSummary.class));
    }

    @Test
    void pagedBindingRowMapsManagementClassificationExpiryAndDatabaseStatus() throws Exception {
        Configuration configuration = configuration();
        OffsetDateTime expiresAt = OffsetDateTime.parse("2027-04-01T12:00:00Z");
        OffsetDateTime reviewDueAt = OffsetDateTime.parse("2027-03-15T12:00:00Z");
        OffsetDateTime lastReviewedAt = OffsetDateTime.parse("2027-01-01T12:00:00Z");
        Map<String, Object> row = Map.ofEntries(Map.entry("role_id", 2L), Map.entry("code", "ROLE_ADMIN"),
                Map.entry("name", "管理角色"), Map.entry("management_review_scope", true),
                Map.entry("grant_id", 71L), Map.entry("expires_at", expiresAt),
                Map.entry("review_due_at", reviewDueAt), Map.entry("last_reviewed_at", lastReviewedAt),
                Map.entry("revision", 4L), Map.entry("active", true),
                Map.entry("review_status", "UPCOMING_REVIEW"));
        Map<String, Object> parameters = Map.of("userId", 7L, "afterId", 1L, "fetch", 2,
                "managementPermissionCodes", Permission.managementReviewCodes(), "upcomingWindowDays", 30);

        UserRoleBindingSummary result = MapperRowStub.readOne(configuration,
                IdentityQueryMapper.class.getName() + ".roles", parameters, row, UserRoleBindingSummary.class);

        assertThat(result.managementReviewScope()).isTrue();
        assertThat(result.grantId()).isEqualTo(71L);
        assertThat(result.expiresAt()).isEqualTo(expiresAt);
        assertThat(result.reviewDueAt()).isEqualTo(reviewDueAt);
        assertThat(result.lastReviewedAt()).isEqualTo(lastReviewedAt);
        assertThat(result.revision()).isEqualTo(4L);
        assertThat(result.active()).isTrue();
        assertThat(result.reviewStatus()).isEqualTo("UPCOMING_REVIEW");
    }

    @Test
    void ordinaryRoleProjectionDoesNotExposeManagementReviewFacts() throws Exception {
        Configuration configuration = configuration();
        Map<String, Object> row = new HashMap<>();
        row.put("role_id", 3L);
        row.put("code", "ROLE_READER");
        row.put("name", "普通读取角色");
        row.put("management_review_scope", false);
        row.put("grant_id", 72L);
        row.put("expires_at", null);
        row.put("review_due_at", null);
        row.put("last_reviewed_at", null);
        row.put("revision", 1L);
        row.put("active", null);
        row.put("review_status", null);
        Map<String, Object> parameters = Map.of("userId", 7L, "afterId", 2L, "fetch", 2,
                "managementPermissionCodes", Permission.managementReviewCodes(), "upcomingWindowDays", 30);

        UserRoleBindingSummary result = MapperRowStub.readOne(configuration,
                IdentityQueryMapper.class.getName() + ".roles", parameters, row, UserRoleBindingSummary.class);

        assertThat(result.managementReviewScope()).isFalse();
        assertThat(result.grantId()).isEqualTo(72L);
        assertThat(result.expiresAt()).isNull();
        assertThat(result.reviewDueAt()).isNull();
        assertThat(result.lastReviewedAt()).isNull();
        assertThat(result.active()).isNull();
        assertThat(result.reviewStatus()).isNull();
    }

    private static Configuration configuration() {
        Configuration configuration = new Configuration();
        configuration.setMapUnderscoreToCamelCase(true);
        configuration.addMapper(IdentityDepartmentMapper.class);
        configuration.addMapper(IdentityQueryMapper.class);
        return configuration;
    }
}
