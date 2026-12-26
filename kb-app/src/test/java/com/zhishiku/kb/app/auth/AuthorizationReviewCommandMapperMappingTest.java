package com.zhishiku.kb.app.auth;

import com.zhishiku.kb.app.auth.mapper.AuthorizationReviewCommandMapper;
import com.zhishiku.kb.app.auth.model.AuthorizationReviewGrant;
import com.zhishiku.kb.app.auth.model.AuthorizationReviewRoleBindingKey;
import com.zhishiku.kb.app.auth.model.Permission;
import com.zhishiku.kb.app.support.MapperRowStub;
import org.apache.ibatis.session.Configuration;
import org.junit.jupiter.api.Test;

import java.time.OffsetDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class AuthorizationReviewCommandMapperMappingTest {
    @Test
    void lockQueriesLockTheCurrentSourceAndComputeDatabaseTimeFacts() {
        Configuration configuration = configuration();
        var currentDocument = configuration.getMappedStatement(AuthorizationReviewCommandMapper.class.getName()
                + ".lockCurrentDocumentSpace").getBoundSql(Map.of("documentId", 42L)).getSql();
        var space = configuration.getMappedStatement(AuthorizationReviewCommandMapper.class.getName()
                + ".lockSpaceGrant").getBoundSql(Map.of("grantId", 41L, "upcomingWindowDays", 30)).getSql();
        var document = configuration.getMappedStatement(AuthorizationReviewCommandMapper.class.getName()
                + ".lockDocumentGrant").getBoundSql(Map.of("grantId", 42L, "upcomingWindowDays", 30)).getSql();
        var role = configuration.getMappedStatement(AuthorizationReviewCommandMapper.class.getName()
                + ".lockUserRoleGrant").getBoundSql(Map.of("grantId", 43L,
                "managementPermissionCodes", Permission.managementReviewCodes(), "upcomingWindowDays", 30)).getSql();

        assertThat(space).contains("FROM kb_space_acl a", "FOR UPDATE OF a", "statement_timestamp()",
                "'REVIEW_DUE'", "'UPCOMING_REVIEW'");
        assertThat(document).contains("JOIN kb_document d", "d.status <> 'deleted'", "FOR UPDATE OF a, d");
        assertThat(currentDocument).contains("d.status <> 'deleted'").doesNotContain("&lt;");
        assertThat(role).contains("FROM sys_user_role ur", "sys_role_permission rp", "rp.permission IN",
                "FOR UPDATE OF ur");
    }

    @Test
    void reviewUpdatesIncrementRevisionAndNeverChangeAuthorizationExpiry() {
        Configuration configuration = configuration();
        String space = configuration.getMappedStatement(AuthorizationReviewCommandMapper.class.getName()
                + ".confirmSpaceGrant").getBoundSql(Map.of("grantId", 41L, "expectedRevision", 4L,
                "reviewCycleDays", 180)).getSql();
        String document = configuration.getMappedStatement(AuthorizationReviewCommandMapper.class.getName()
                + ".confirmDocumentGrant").getBoundSql(Map.of("grantId", 42L, "expectedRevision", 4L,
                "reviewCycleDays", 180)).getSql();
        String role = configuration.getMappedStatement(AuthorizationReviewCommandMapper.class.getName()
                + ".confirmUserRoleGrant").getBoundSql(Map.of("grantId", 43L, "expectedRevision", 4L,
                "reviewCycleDays", 180)).getSql();

        for (String sql : List.of(space, document, role)) {
            assertThat(sql).contains("last_reviewed_at = statement_timestamp()", "review_due_at = LEAST(",
                    "COALESCE(expires_at, 'infinity'::timestamptz)", "revision = revision + 1",
                    "revision = ?", "statement_timestamp()");
            assertThat(sql).doesNotContain("SET expires_at");
        }
        assertThat(document).contains("d.status <> 'deleted'");
    }

    @Test
    void reviewCycleChangeDoesNotMarkTheGrantAsReviewed() {
        Configuration configuration = configuration();
        String space = configuration.getMappedStatement(AuthorizationReviewCommandMapper.class.getName()
                + ".changeSpaceReviewCycle").getBoundSql(Map.of("grantId", 41L, "expectedRevision", 4L,
                "reviewCycleDays", 180)).getSql();
        String document = configuration.getMappedStatement(AuthorizationReviewCommandMapper.class.getName()
                + ".changeDocumentReviewCycle").getBoundSql(Map.of("grantId", 42L, "expectedRevision", 4L,
                "reviewCycleDays", 180)).getSql();
        String role = configuration.getMappedStatement(AuthorizationReviewCommandMapper.class.getName()
                + ".changeUserRoleReviewCycle").getBoundSql(Map.of("grantId", 43L, "expectedRevision", 4L,
                "reviewCycleDays", 180)).getSql();

        for (String sql : List.of(space, document, role)) {
            assertThat(sql).contains("review_due_at = LEAST(", "revision = revision + 1", "revision = ?",
                    "expires_at > statement_timestamp()");
            assertThat(sql).doesNotContain("last_reviewed_at =", "SET expires_at");
        }
    }

    @Test
    void revokeAndEventStatementsBindRevisionAndPersistOneAtomicDecisionFact() {
        Configuration configuration = configuration();
        String revoke = configuration.getMappedStatement(AuthorizationReviewCommandMapper.class.getName()
                + ".revokeUserRoleGrant").getBoundSql(Map.of("grantId", 43L, "expectedRevision", 4L)).getSql();
        Map<String, Object> eventParameters = new HashMap<>();
        eventParameters.put("sourceKind", "USER_ROLE");
        eventParameters.put("grantId", 43L);
        eventParameters.put("revision", 4L);
        eventParameters.put("actorUserId", 7L);
        eventParameters.put("operationScope", "AUTHORIZATION_REVIEW_DECISION");
        eventParameters.put("requestId", "request-1");
        eventParameters.put("action", "CONFIRMED");
        eventParameters.put("beforeExpiresAt", null);
        eventParameters.put("afterExpiresAt", null);
        eventParameters.put("beforeReviewDueAt", OffsetDateTime.parse("2027-01-01T00:00:00Z"));
        eventParameters.put("afterReviewDueAt", OffsetDateTime.parse("2027-07-01T00:00:00Z"));
        String event = configuration.getMappedStatement(AuthorizationReviewCommandMapper.class.getName()
                + ".appendReviewEvent").getBoundSql(eventParameters).getSql();

        assertThat(revoke).contains("DELETE FROM sys_user_role", "grant_id = ?", "revision = ?");
        assertThat(event).contains("INSERT INTO sys_authorization_review_event", "source_revision",
                "operation_scope", "request_id", "before_review_due_at", "after_review_due_at",
                "statement_timestamp()");
    }

    @Test
    void lockResultMappingPreservesTargetAndCurrentStatusFacts() throws Exception {
        Configuration configuration = configuration();
        Map<String, Object> row = new HashMap<>();
        row.put("authorization_type", "DOCUMENT_ACL");
        row.put("grant_id", 42L);
        row.put("revision", 5L);
        row.put("space_id", 9L);
        row.put("document_id", 42L);
        row.put("user_id", null);
        row.put("role_id", null);
        row.put("principal_type_code", (short) 1);
        row.put("principal_id", 7L);
        row.put("permission", "view");
        row.put("expires_at", OffsetDateTime.parse("2027-01-01T00:00:00Z"));
        row.put("review_due_at", OffsetDateTime.parse("2026-12-20T00:00:00Z"));
        row.put("last_reviewed_at", OffsetDateTime.parse("2026-11-01T00:00:00Z"));
        row.put("active", true);
        row.put("review_status", "REVIEW_DUE");

        AuthorizationReviewGrant result = MapperRowStub.readOne(configuration,
                AuthorizationReviewCommandMapper.class.getName() + ".lockDocumentGrant",
                Map.of("grantId", 42L, "upcomingWindowDays", 30), row, AuthorizationReviewGrant.class);

        assertThat(result.documentId()).isEqualTo(42L);
        assertThat(result.spaceId()).isEqualTo(9L);
        assertThat(result.principalTypeCode()).isEqualTo((short) 1);
        assertThat(result.active()).isTrue();
        assertThat(result.reviewStatus()).isEqualTo("REVIEW_DUE");

        Map<String, Object> roleKeyRow = Map.of("user_id", 7L, "role_id", 2L);
        AuthorizationReviewRoleBindingKey roleKey = MapperRowStub.readOne(configuration,
                AuthorizationReviewCommandMapper.class.getName() + ".findRoleBindingKeyByGrantId",
                Map.of("grantId", 43L), roleKeyRow, AuthorizationReviewRoleBindingKey.class);
        assertThat(roleKey).isEqualTo(new AuthorizationReviewRoleBindingKey(7L, 2L));
    }

    private static Configuration configuration() {
        Configuration configuration = new Configuration();
        configuration.setMapUnderscoreToCamelCase(true);
        configuration.addMapper(AuthorizationReviewCommandMapper.class);
        return configuration;
    }
}
