package com.zhishiku.kb.app.knowledgegap;

import com.zhishiku.kb.app.knowledgegap.mapper.KnowledgeGapTopicMapper;
import com.zhishiku.kb.app.knowledgegap.model.KnowledgeGapTopicRows;
import com.zhishiku.kb.app.support.MapperRowStub;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/** 主题目录 MyBatis 映射和 SQL 参数绑定静态检查；不执行数据库查询。 */
class KnowledgeGapTopicMappingTest {
    private static final String NAMESPACE = KnowledgeGapTopicMapper.class.getName() + ".";

    @Test
    void loadsTopicAndCommandRowsWithoutLosingExactIdsOrDigest() throws Exception {
        var configuration = MapperRowStub.configuration("/mapper/KnowledgeGapTopicMapper.xml");
        Instant now = Instant.parse("2026-12-12T00:00:00Z");
        var topicRow = new LinkedHashMap<String, Object>();
        topicRow.put("id", 9007199254740993L);
        topicRow.put("name", "规范主题");
        topicRow.put("enabled", false);
        topicRow.put("version", 2L);
        topicRow.put("created_by", 9007199254740995L);
        topicRow.put("created_at", now);
        topicRow.put("updated_at", now.plusSeconds(1));
        var topic = MapperRowStub.readOne(configuration, NAMESPACE + "find", Map.of("topicId", 9007199254740993L),
                topicRow, KnowledgeGapTopicRows.Topic.class);
        assertThat(topic.id()).isEqualTo(9007199254740993L);
        assertThat(topic.createdBy()).isEqualTo(9007199254740995L);
        assertThat(topic.toString()).doesNotContain(topic.name());

        var commandRow = new LinkedHashMap<String, Object>();
        commandRow.put("request_id", "request-1");
        commandRow.put("actor_user_id", 9007199254740995L);
        commandRow.put("operation", "RENAME");
        commandRow.put("topic_id", 9007199254740993L);
        commandRow.put("expected_version", 1L);
        commandRow.put("input_digest", "a".repeat(64));
        commandRow.put("result_topic_id", 9007199254740993L);
        commandRow.put("result_version", 2L);
        var command = MapperRowStub.readOne(configuration, NAMESPACE + "command", Map.of("requestId", "request-1"),
                commandRow, KnowledgeGapTopicRows.Command.class);
        assertThat(command.resultTopicId()).isEqualTo(9007199254740993L);
        assertThat(command.inputDigest()).isEqualTo("a".repeat(64));
        assertThat(command.toString()).doesNotContain("request-1", "a".repeat(64));
    }

    @Test
    void catalogSqlKeepsNamesReservedAcrossDisabledRowsAndBindsOptimisticVersions() throws Exception {
        var configuration = MapperRowStub.configuration("/mapper/KnowledgeGapTopicMapper.xml");
        String list = sql(configuration, "list", Map.of());
        String insert = sql(configuration, "insertTopic", Map.of("name", "normalized", "actorUserId", 7L));
        String findName = sql(configuration, "findByName", Map.of("name", "normalized"));
        String rename = sql(configuration, "rename", Map.of("topicId", 9L, "expectedVersion", 1L, "name", "next"));
        String enabled = sql(configuration, "setEnabled", Map.of("topicId", 9L, "expectedVersion", 2L, "enabled", false));
        String lock = sql(configuration, "lockCatalog", null);
        String catalogRevision = sql(configuration, "catalogRevision", null);
        String advanceCatalogRevision = sql(configuration, "advanceCatalogRevision", Map.of("expectedRevision", 4L));
        String insertCommand = sql(configuration, "insertCommand", Map.of("command", new KnowledgeGapTopicRows.Command(
                "request", 7, "CREATE", null, null, "b".repeat(64), 9, 0)));

        assertThat(list).contains("from kb_knowledge_gap_topic order by name, id");
        assertThat(findName).contains("where name = ?").doesNotContain("enabled = true");
        assertThat(insert).contains("on conflict (name) do nothing", "returning", "created_by");
        assertThat(rename).contains("version = version + 1", "where id = ? and version = ?", "returning");
        assertThat(enabled).contains("enabled = ?", "version = version + 1", "where id = ? and version = ?");
        assertThat(lock).contains("pg_advisory_xact_lock(913705, 49)");
        assertThat(catalogRevision).contains("from kb_knowledge_gap_topic_catalog_state where id = 1");
        assertThat(advanceCatalogRevision).contains("revision = revision + 1", "revision = ?", "revision < 9223372036854775807");
        assertThat(insertCommand).contains("kb_knowledge_gap_topic_command", "input_digest", "result_topic_id")
                .doesNotContain("name");
    }

    @Test
    void classificationRowsPreserveExactIdsNullableTopicsAndDatabaseTime() throws Exception {
        var configuration = MapperRowStub.configuration("/mapper/KnowledgeGapTopicMapper.xml");
        Instant now = Instant.parse("2026-12-12T00:00:00Z");
        var assignmentRow = new LinkedHashMap<String, Object>();
        assignmentRow.put("gap_id", 9007199254740993L);
        assignmentRow.put("current_topic_id", 9007199254740995L);
        assignmentRow.put("topic_revision", 4L);
        assignmentRow.put("current_topic_name", "稳定主题");
        assignmentRow.put("current_topic_enabled", false);
        var assignment = MapperRowStub.readOne(configuration, NAMESPACE + "assignment",
                Map.of("gapId", 9007199254740993L), assignmentRow, KnowledgeGapTopicRows.Assignment.class);
        assertThat(assignment.gapId()).isEqualTo(9007199254740993L);
        assertThat(assignment.currentTopicId()).isEqualTo(9007199254740995L);
        assertThat(assignment.topicRevision()).isEqualTo(4L);
        assertThat(assignment.currentTopicEnabled()).isFalse();

        var commandRow = new LinkedHashMap<String, Object>();
        commandRow.put("request_id", "classification-request");
        commandRow.put("actor_user_id", 9007199254740995L);
        commandRow.put("gap_id", 9007199254740993L);
        commandRow.put("expected_topic_revision", 3L);
        commandRow.put("input_digest", "c".repeat(64));
        commandRow.put("result_topic_id", 9007199254740997L);
        commandRow.put("result_topic_revision", 4L);
        commandRow.put("changed", true);
        var command = MapperRowStub.readOne(configuration, NAMESPACE + "classificationCommand",
                Map.of("requestId", "classification-request"), commandRow,
                KnowledgeGapTopicRows.ClassificationCommand.class);
        assertThat(command.resultTopicId()).isEqualTo(9007199254740997L);
        assertThat(command.inputDigest()).isEqualTo("c".repeat(64));
        assertThat(command.toString()).doesNotContain("classification-request", "c".repeat(64));

        var historyRow = new LinkedHashMap<String, Object>();
        historyRow.put("gap_id", 9007199254740993L);
        historyRow.put("revision", 4L);
        historyRow.put("from_topic_id", 9007199254740995L);
        historyRow.put("from_topic_name", "舊主題");
        historyRow.put("from_topic_enabled", false);
        historyRow.put("to_topic_id", null);
        historyRow.put("to_topic_name", null);
        historyRow.put("to_topic_enabled", null);
        historyRow.put("actor_user_id", 9007199254740997L);
        historyRow.put("occurred_at", now);
        var history = MapperRowStub.readOne(configuration, NAMESPACE + "history",
                Map.of("gapId", 9007199254740993L, "afterRevision", 3L, "limit", 21), historyRow,
                KnowledgeGapTopicRows.History.class);
        assertThat(history.fromTopicId()).isEqualTo(9007199254740995L);
        assertThat(history.toTopicId()).isNull();
        assertThat(history.toTopicName()).isNull();
        assertThat(history.actorUserId()).isEqualTo(9007199254740997L);
        assertThat(history.occurredAt()).isEqualTo(now);
    }

    @Test
    void classificationSqlUsesTopicRevisionHistoryAndRequestLockWithoutWorkflowWrites() throws Exception {
        var topicConfiguration = MapperRowStub.configuration("/mapper/KnowledgeGapTopicMapper.xml");
        var gapConfiguration = MapperRowStub.configuration("/mapper/KnowledgeGapMapper.xml");
        String lock = sql(topicConfiguration, "lockClassificationRequest", Map.of("requestId", "request"));
        String assignment = sql(topicConfiguration, "assignment", Map.of("gapId", 11L));
        String history = sql(topicConfiguration, "history", Map.of("gapId", 11L, "afterRevision", 2L, "limit", 21));
        String insertHistory = sql(topicConfiguration, "insertHistory", Map.of("history",
                new KnowledgeGapTopicRows.History(11, 3, 8L, "旧", false, 9L, "新", true, 7, null)));
        String update = gapConfiguration.getMappedStatement(
                        com.zhishiku.kb.app.knowledgegap.mapper.KnowledgeGapMapper.class.getName()
                                + ".updateTopicClassification")
                .getBoundSql(Map.of("gapId", 11L, "expectedTopicRevision", 2L, "topicId", 9L, "topicRevision", 3L))
                .getSql().replaceAll("\\s+", " ").toLowerCase(Locale.ROOT);

        assertThat(lock).contains("pg_advisory_xact_lock", "knowledge-gap-topic-classification:");
        assertThat(assignment).contains("current_topic_id", "topic_revision", "left join kb_knowledge_gap_topic");
        assertThat(history).contains("h.revision > ?", "order by h.revision asc", "limit ?")
                .doesNotContain("description", "entry_body", "workflow");
        assertThat(insertHistory).contains("kb_knowledge_gap_topic_history", "from_topic_id", "to_topic_id", "actor_user_id")
                .doesNotContain("name", "description");
        assertThat(update).contains("current_topic_id = ?", "topic_revision = ?", "state not in")
                .doesNotContain("version =", "updated_at", "description");
    }

    private static String sql(org.apache.ibatis.session.Configuration configuration, String statement,
                              Object parameters) {
        return configuration.getMappedStatement(NAMESPACE + statement).getBoundSql(parameters).getSql()
                .replaceAll("\\s+", " ").toLowerCase(Locale.ROOT);
    }
}
