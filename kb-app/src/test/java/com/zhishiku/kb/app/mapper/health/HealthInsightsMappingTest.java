package com.zhishiku.kb.app.mapper.health;

import com.zhishiku.kb.app.domain.dto.health.HealthInsightsRows;
import com.zhishiku.kb.app.domain.dto.health.HealthInsightsSelection;
import com.zhishiku.kb.app.support.MapperRowStub;
import org.apache.ibatis.builder.xml.XMLMapperBuilder;
import org.apache.ibatis.io.Resources;
import org.apache.ibatis.scripting.defaults.DefaultParameterHandler;
import org.apache.ibatis.session.Configuration;
import org.junit.jupiter.api.Test;

import java.sql.PreparedStatement;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

/** 洞察 Mapper 静态装载、参数绑定与行投影检查；不执行 SQL。 */
class HealthInsightsMappingTest {
    private Configuration configuration() throws Exception {
        var configuration = new Configuration();
        for (String resource : List.of("mapper/AuthorizationRules.xml", "mapper/DocumentMapper.xml",
                "mapper/DocumentReviewEligibilityMapper.xml", "mapper/stewardship/StewardshipMapper.xml",
                "mapper/health/HealthInsightsMapper.xml")) {
            try (var input = Resources.getResourceAsStream(resource)) {
                new XMLMapperBuilder(input, configuration, resource, configuration.getSqlFragments()).parse();
            }
        }
        return configuration;
    }

    @Test
    void bothQueriesBindTheSameSpaceDateWindowAndCurrentAuthorization() throws Exception {
        var configuration = configuration();
        var selection = selection();
        var params = Map.<String, Object>of("selection", selection);

        for (String method : List.of("scoreFacts", "topicAggregates")) {
            var statement = configuration.getMappedStatement(HealthInsightsMapper.class.getName() + "." + method);
            var bound = statement.getBoundSql(params);
            new DefaultParameterHandler(statement, params, bound).setParameters(mock(PreparedStatement.class));
            assertThat(statement.getTimeout()).isEqualTo(3);
            assertThat(statement.isUseCache()).isFalse();
            assertThat(bound.getParameterObject()).isSameAs(params);
        }
    }

    @Test
    void scoreAndTopicRowsRetainExactCountsAndHideOnlyInternalThresholdFacts() throws Exception {
        var configuration = configuration();
        var scoreRow = new LinkedHashMap<String, Object>();
        scoreRow.put("active_documents", "9223372036854775807");
        scoreRow.put("stewardship_unassigned", "1");
        scoreRow.put("stewardship_needs_reassign", "2");
        scoreRow.put("stewardship_overdue", "3");
        scoreRow.put("stewardship_due_soon", "4");
        scoreRow.put("stewardship_ok", "9223372036854775797");
        scoreRow.put("applicability_expired", "5");
        scoreRow.put("applicability_expiring_soon", "6");
        scoreRow.put("applicability_effective", "7");
        scoreRow.put("applicability_undeclared", "8");
        scoreRow.put("applicability_not_yet_effective", "9");
        scoreRow.put("no_current_published_version", "10");
        scoreRow.put("unreadable_current_version", "11");
        var score = MapperRowStub.readOne(configuration, HealthInsightsMapper.class.getName() + ".scoreFacts",
                Map.of("selection", selection()), scoreRow, HealthInsightsRows.ScoreFacts.class);
        assertThat(score.activeDocuments()).isEqualTo("9223372036854775807");
        assertThat(score.unreadableCurrentVersion()).isEqualTo("11");
        assertThat(score.toString()).doesNotContain("9223372036854775807");

        var topicRow = new LinkedHashMap<String, Object>();
        topicRow.put("topic_id", 9007199254740993L);
        topicRow.put("name", "当前名称");
        topicRow.put("enabled", false);
        topicRow.put("question_count", "15");
        topicRow.put("open_question_count", "12");
        topicRow.put("distinct_reporter_count", "3");
        var topic = MapperRowStub.readOne(configuration, HealthInsightsMapper.class.getName() + ".topicAggregates",
                Map.of("selection", selection()), topicRow, HealthInsightsRows.TopicAggregate.class);
        assertThat(topic.topicId()).isEqualTo(9007199254740993L);
        assertThat(topic.distinctReporterCount()).isEqualTo("3");
        assertThat(topic.toString()).doesNotContain("当前名称", "15");
    }

    @Test
    void mapperSqlLimitsScopeWindowAndPrivacyBeforeReturningTopicRows() throws Exception {
        var configuration = configuration();
        var params = Map.<String, Object>of("selection", selection());
        String scoreSql = sql(configuration, "scoreFacts", params);
        String topicSql = sql(configuration, "topicAggregates", params);

        assertThat(scoreSql).contains("d.space_id = ?", "d.status not in ('deleted', 'archived')",
                "readable_version.security_level <= ?", "publication_evidence in ('published', 'observed_current')",
                "kb_document_acl", "a.permission = ?", "current_version_id", "unreadable_current_version")
                .doesNotContain("d.title", "description", "entry_body", "text_content");
        assertThat(topicSql).contains("gap.space_id = ?", "gap.state <> 'withdrawn'", "gap.current_topic_id",
                "count(distinct gap.reporter_user_id) >= 3", "gap.created_at >=", "gap.created_at <",
                "order by count(gap.id) desc, topic.id asc")
                .doesNotContain("gap.description", "gap_entry", "reporter_user_id,", "select *");
    }

    private static HealthInsightsSelection selection() {
        return new HealthInsightsSelection(9, LocalDate.of(2026, 12, 12), LocalDate.of(2026, 9, 14),
                LocalDate.of(2026, 12, 12), "Asia/Shanghai", List.of(9L), List.of("1:7"), (short) 2);
    }

    private static String sql(Configuration configuration, String method, Object params) {
        return configuration.getMappedStatement(HealthInsightsMapper.class.getName() + "." + method)
                .getBoundSql(params).getSql().replaceAll("\\s+", " ").toLowerCase(java.util.Locale.ROOT);
    }
}
