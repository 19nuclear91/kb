package com.zhishiku.kb.app.auth;

import com.zhishiku.kb.app.auth.mapper.AuthorizationReviewMapper;
import com.zhishiku.kb.app.auth.model.AuthorizationReviewFilter;
import com.zhishiku.kb.app.auth.model.AuthorizationReviewRow;
import com.zhishiku.kb.app.auth.model.Permission;
import com.zhishiku.kb.app.support.MapperRowStub;
import org.apache.ibatis.session.Configuration;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.HashMap;
import java.time.OffsetDateTime;

import static org.assertj.core.api.Assertions.assertThat;

class AuthorizationReviewMapperMappingTest {

    @Test
    void unifiedQueryRechecksResourceScopeAndComputesSeparateDatabaseTimeStates() {
        Configuration configuration = configuration();
        AuthorizationReviewFilter filter = new AuthorizationReviewFilter(null, "REVIEW_DUE", 7L,
                List.of(3L, 9L), false, true, true, true,
                Permission.managementReviewCodes(), null, null, 30, 21);

        String sql = configuration.getMappedStatement(AuthorizationReviewMapper.class.getName() + ".list")
                .getBoundSql(java.util.Map.of("f", filter)).getSql();

        assertThat(sql).contains("WITH current_grants AS", "FROM kb_space_acl", "FROM kb_document_acl",
                "FROM sys_user_role", "e.action = 'REVOKED'", "JOIN sys_identity_audit",
                "g.space_id IN", "d.status <> 'deleted'", "statement_timestamp()", "'REVIEW_DUE'",
                "'EXPIRED'", "'NOT_EVALUATED'", "management_scope_current",
                "scope_event.source_kind = 'USER_ROLE'", "scope_event.source_grant_id = ur.grant_id",
                "reviewGrants", "jsonb_array_elements", "ORDER BY g.grant_id ASC, g.source_rank ASC");
        assertThat(configuration.getMappedStatement(AuthorizationReviewMapper.class.getName() + ".list")
                .getResultMaps()).anySatisfy(resultMap -> assertThat(resultMap.getType())
                .isEqualTo(AuthorizationReviewRow.class));
    }

    @Test
    void continuationUsesStableGrantAndSourceTuple() {
        Configuration configuration = configuration();
        AuthorizationReviewFilter filter = new AuthorizationReviewFilter("SPACE_ACL", "EXPIRED", 7L,
                List.of(3L), false, true, false, false, Permission.managementReviewCodes(), 15L, 2,
                30, 21);

        String sql = configuration.getMappedStatement(AuthorizationReviewMapper.class.getName() + ".list")
                .getBoundSql(java.util.Map.of("f", filter)).getSql();

        assertThat(sql).contains("g.authorization_type = ?", "g.grant_id, g.source_rank",
                "? IN ('EXPIRED', 'REVOKED')", "(g.grant_id, g.source_rank) > (?, ?)");
    }

    @Test
    void rowMappingKeepsExpiredAuthorizationSeparateFromOverdueReview() throws Exception {
        Configuration configuration = MapperRowStub.configuration("/mapper/SpaceMapper.xml");
        configuration.addMapper(AuthorizationReviewMapper.class);
        var filter = new AuthorizationReviewFilter("SPACE_ACL", "EXPIRED", 7L, List.of(3L), false,
                true, false, false, Permission.managementReviewCodes(), null, null, 30, 2);
        var row = new HashMap<String, Object>();
        row.put("source_rank", 1);
        row.put("authorization_type", "SPACE_ACL");
        row.put("grant_id", 41L);
        row.put("revision", 4L);
        row.put("space_id", 3L);
        row.put("document_id", null);
        row.put("user_id", null);
        row.put("role_id", null);
        row.put("principal_type", "USER");
        row.put("principal_id", 7L);
        row.put("permission", "view");
        row.put("expires_at", OffsetDateTime.parse("2026-12-01T00:00:00Z"));
        row.put("review_due_at", OffsetDateTime.parse("2026-11-01T00:00:00Z"));
        row.put("last_reviewed_at", null);
        row.put("authorization_status", "EXPIRED");
        row.put("review_status", "REVIEW_DUE");

        AuthorizationReviewRow result = MapperRowStub.readOne(configuration,
                AuthorizationReviewMapper.class.getName() + ".list", java.util.Map.of("f", filter),
                row, AuthorizationReviewRow.class);

        assertThat(result.authorizationStatus()).isEqualTo("EXPIRED");
        assertThat(result.reviewStatus()).isEqualTo("REVIEW_DUE");
        assertThat(result.toItem().principalType()).isEqualTo("USER");
        assertThat(result.toItem().authorizationStatus()).isEqualTo("EXPIRED");
    }

    private static Configuration configuration() {
        Configuration configuration = new Configuration();
        configuration.setMapUnderscoreToCamelCase(true);
        configuration.addMapper(AuthorizationReviewMapper.class);
        return configuration;
    }
}
