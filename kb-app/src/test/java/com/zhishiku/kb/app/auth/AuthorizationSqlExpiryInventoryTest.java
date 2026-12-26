package com.zhishiku.kb.app.auth;

import com.zhishiku.kb.app.space.mapper.DocumentRelocationMapper;
import org.apache.ibatis.annotations.Select;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;

/** 直接 ACL 授权查询清单；历史管理投影与关系清理不在此处过滤。 */
class AuthorizationSqlExpiryInventoryTest {
    private static final Map<String, Integer> XML_AUTHORIZATION_PREDICATES = Map.ofEntries(
            Map.entry("/mapper/SearchMapper.xml", 1),
            Map.entry("/mapper/DocumentReviewEligibilityMapper.xml", 4),
            Map.entry("/mapper/DocumentMapper.xml", 1),
            Map.entry("/mapper/DocumentCommentTargetMapper.xml", 2),
            Map.entry("/mapper/DocumentReviewMapper.xml", 1),
            Map.entry("/mapper/health/HealthScanMapper.xml", 2),
            Map.entry("/mapper/stewardship/StewardshipMapper.xml", 2),
            Map.entry("/mapper/answercard/AnswerCardQueryMapper.xml", 7),
            Map.entry("/mapper/answercard/AnswerCardImpactQueryMapper.xml", 5),
            Map.entry("/mapper/answercard/AnswerCardImpactWorkMapper.xml", 10),
            Map.entry("/mapper/UserNotificationMapper.xml", 8));

    @Test
    void everyInventoriedDirectAuthorizationPredicateUsesPostgresTime() throws Exception {
        for (Map.Entry<String, Integer> entry : XML_AUTHORIZATION_PREDICATES.entrySet()) {
            String sql = normalizedResource(entry.getKey());
            int expiryPredicates = expiryPredicates(sql);

            assertThat(expiryPredicates)
                    .as(entry.getKey() + " direct ACL authorization predicates")
                    .isEqualTo(entry.getValue());
        }
    }

    @Test
    void relocationClearanceReceiptCountsOnlyCurrentlyEffectiveSpaceViews() throws Exception {
        Select select = DocumentRelocationMapper.class
                .getMethod("listViewPrincipals", long.class)
                .getAnnotation(Select.class);

        assertThat(select).isNotNull();
        assertThat(String.join(" ", select.value()))
                .contains("a.expires_at IS NULL OR a.expires_at > statement_timestamp()");
    }

    private String normalizedResource(String path) throws IOException {
        try (var input = Objects.requireNonNull(getClass().getResourceAsStream(path))) {
            return new String(input.readAllBytes(), StandardCharsets.UTF_8)
                    .replaceAll("(?s)<!--.*?-->", "")
                    .replaceAll("\\s+", " ")
                    .replace("&gt;", ">")
                    .toLowerCase(Locale.ROOT);
        }
    }

    private static int expiryPredicates(String sql) {
        Pattern pattern = Pattern.compile("expires_at is null or [a-z_]+\\.expires_at > statement_timestamp\\(\\)");
        Matcher matcher = pattern.matcher(sql);
        int count = 0;
        while (matcher.find()) {
            count++;
        }
        return count;
    }
}
