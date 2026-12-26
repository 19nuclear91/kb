package com.zhishiku.kb.app.auth;

import com.zhishiku.kb.app.auth.mapper.IdentityQueryMapper;
import org.apache.ibatis.annotations.Select;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;

/** 角色权限 SQL 清单；历史用户/角色管理投影不作为授权来源。 */
class RoleBindingExpirySqlInventoryTest {
    private static final Map<String, Integer> EFFECTIVE_ROLE_PERMISSION_PREDICATES = Map.ofEntries(
            Map.entry("/mapper/DocumentReviewEligibilityMapper.xml", 1),
            Map.entry("/mapper/DocumentAclMapper.xml", 1),
            Map.entry("/mapper/KnowledgeGapAssigneeMapper.xml", 1),
            Map.entry("/mapper/KnowledgeGapMapper.xml", 3),
            Map.entry("/mapper/SpaceMapper.xml", 2),
            Map.entry("/mapper/answercard/AnswerCardQueryMapper.xml", 3),
            Map.entry("/mapper/answercard/AnswerCardImpactQueryMapper.xml", 2),
            Map.entry("/mapper/answercard/AnswerCardImpactWorkMapper.xml", 4),
            Map.entry("/mapper/UserNotificationMapper.xml", 3));

    @Test
    void everyInventoriedRolePermissionQueryUsesDatabaseTime() throws Exception {
        for (Map.Entry<String, Integer> entry : EFFECTIVE_ROLE_PERMISSION_PREDICATES.entrySet()) {
            String sql = normalizedResource(entry.getKey());

            assertThat(activeRolePredicates(sql))
                    .as(entry.getKey() + " effective role-binding predicates")
                    .isEqualTo(entry.getValue());
        }
    }

    @Test
    void identityRoleProjectionKeepsExpiredBindingsAvailableToManagers() throws Exception {
        Select select = IdentityQueryMapper.class
                .getMethod("roles", long.class, Long.class, int.class, List.class, int.class)
                .getAnnotation(Select.class);
        String sql = String.join(" ", select.value());

        assertThat(sql).contains("FROM sys_user_role ur", "WHERE ur.user_id = #{userId}")
                .contains("management_review_scope", "review_status", "EXPIRED", "statement_timestamp()",
                        "managementPermissionCodes")
                .doesNotContain("AND ur.expires_at IS NULL", "AND ur.expires_at > statement_timestamp()");
    }

    private String normalizedResource(String path) throws IOException {
        try (var input = Objects.requireNonNull(getClass().getResourceAsStream(path))) {
            return new String(input.readAllBytes(), StandardCharsets.UTF_8)
                    .replaceAll("(?s)<!--.*?-->", "")
                    .replace("&gt;", ">")
                    .replaceAll("\\s+", " ")
                    .toLowerCase(Locale.ROOT);
        }
    }

    private static int activeRolePredicates(String sql) {
        Pattern pattern = Pattern.compile("(?:ur|ga_ur)\\.expires_at is null or (?:ur|ga_ur)\\.expires_at > statement_timestamp\\(\\)");
        Matcher matcher = pattern.matcher(sql);
        int count = 0;
        while (matcher.find()) {
            count++;
        }
        return count;
    }
}
