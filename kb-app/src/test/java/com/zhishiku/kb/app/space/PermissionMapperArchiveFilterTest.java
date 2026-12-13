package com.zhishiku.kb.app.space;

import org.apache.ibatis.builder.xml.XMLMapperBuilder;
import org.apache.ibatis.session.Configuration;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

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
}
