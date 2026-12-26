package com.zhishiku.kb.app.space;

import com.zhishiku.kb.common.conversation.SourceKey;
import com.zhishiku.kb.common.review.VersionAccessPurpose;
import org.apache.ibatis.builder.xml.XMLMapperBuilder;
import org.apache.ibatis.session.Configuration;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 空间范围解析保留归档过滤并放过 manage；文档例外路径另有独立归档检查。
 *
 * <p>这里从 MyBatis XML 加载实际映射并检查展开后的查询，避免测试与 Mapper 的存放形式脱节。
 */
class PermissionMapperArchiveFilterTest {

    private static String visibleSpaceSql(String permission) throws Exception {
        var configuration = new Configuration();
        for (String mapper : List.of("AuthorizationRules", "PermissionMapper")) {
            try (var input = PermissionMapperArchiveFilterTest.class
                    .getResourceAsStream("/mapper/" + mapper + ".xml")) {
                new XMLMapperBuilder(input, configuration, mapper, configuration.getSqlFragments()).parse();
            }
        }
        var statement = configuration.getMappedStatement(
                "com.zhishiku.kb.app.auth.mapper.PermissionMapper.findVisibleSpaceIds");
        return statement.getBoundSql(Map.of("principalKeys", List.of("1:7"), "permission", permission)).getSql();
    }

    private static String visibleVersionsSql() throws Exception {
        var configuration = new Configuration();
        for (String mapper : List.of("AuthorizationRules", "DocumentMapper")) {
            try (var input = PermissionMapperArchiveFilterTest.class
                    .getResourceAsStream("/mapper/" + mapper + ".xml")) {
                new XMLMapperBuilder(input, configuration, mapper, configuration.getSqlFragments()).parse();
            }
        }
        var statement = configuration.getMappedStatement(
                "com.zhishiku.kb.app.document.mapper.DocumentMapper.visibleVersions");
        return statement.getBoundSql(Map.of(
                "sources", List.of(new SourceKey(10L, 20L)),
                "spaceIds", List.of(3L),
                "principalKeys", List.of("1:7"),
                "clearance", (short) 1,
                "purpose", VersionAccessPurpose.INTERACTIVE)).getSql().replaceAll("\\s+", " ");
    }

    @Test
    @DisplayName("可见空间查询必须排除已归档空间")
    void visibleSpaceQueryExcludesArchivedSpaces() throws Exception {
        String sql = visibleSpaceSql("view");

        assertThat(sql).contains("s.archived = false");
    }

    @Test
    @DisplayName("manage 不受归档过滤影响，否则归档后无人能取消归档")
    void manageIsExemptFromArchiveFilter() throws Exception {
        String sql = visibleSpaceSql("manage");

        assertThat(sql)
                .as("归档条件必须允许 manage 权限通过")
                .contains("(s.archived = false OR ? = 'manage')");
    }

    @Test
    @DisplayName("空间 ACL 与文档例外均以数据库语句时间执行严格到期边界")
    void aclGrantRequiresNullExpiryOrStrictlyFutureExpiry() throws Exception {
        String sql = visibleSpaceSql("view");

        assertThat(sql)
                .contains("a.expires_at IS NULL OR a.expires_at > statement_timestamp()")
                .doesNotContain("a.expires_at >= statement_timestamp()");
    }

    @Test
    @DisplayName("受控数据库时间替身确认到期时刻严格失效")
    void exactExpiryBoundaryUsesTheControlledDatabaseTime() throws Exception {
        Instant databaseTime = Instant.parse("2026-12-26T02:00:00Z");
        String sql = visibleSpaceSql("view").replace("statement_timestamp()",
                "TIMESTAMPTZ '" + databaseTime + "'");

        assertThat(sql)
                .contains("a.expires_at > TIMESTAMPTZ '2026-12-26T02:00:00Z'")
                .doesNotContain("a.expires_at >= TIMESTAMPTZ '2026-12-26T02:00:00Z'");
    }

    @Test
    @DisplayName("文档访问保留空间 ACL 与文档例外的并集，两个来源均检查期限")
    void documentAccessKeepsTheCurrentAclUnionWithExpiryPredicates() throws Exception {
        String sql = visibleVersionsSql();

        assertThat(sql)
                .contains("OR EXISTS (SELECT 1 FROM kb_document_acl a")
                .contains("FROM kb_space_acl a")
                .contains("a.expires_at IS NULL OR a.expires_at > statement_timestamp()")
                .contains("a.permission = 'view'");
    }
}
