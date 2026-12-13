package com.zhishiku.kb.app.knowledgegap;

import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.Objects;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;

/** V49 迁移静态结构检查，不连接数据库或执行 SQL。 */
class KnowledgeHealthMigrationSchemaTest {
    @Test
    void migrationAddsFixedScopeTopicHistoryAndBoundedScanTables() throws Exception {
        String sql = normalizedMigration();

        assertThat(sql).contains(
                "create table kb_knowledge_gap_topic_catalog_state",
                "insert into kb_knowledge_gap_topic_catalog_state (id, revision) values (1, 0)",
                "add column space_id bigint references kb_space (id)",
                "add column document_id bigint references kb_document (id)",
                "add constraint ck_gap_document_requires_space",
                "unique (gap_id, revision)",
                "before update or delete on kb_knowledge_gap_topic_history",
                "uq_health_scan_active_space",
                "uq_health_scan_current_result_space",
                "min_cosine_similarity > 0 and min_cosine_similarity <= 1",
                "foreign key (scan_id, space_id, left_document_id, left_version_id)",
                "foreign key (scan_id, space_id, right_document_id, right_version_id)",
                "new.space_id, new.document_id");

        assertThat(table(sql, "kb_health_scan_source"))
                .contains("primary key (scan_id, document_id)",
                        "foreign key (version_id, document_id) references kb_document_version (id, doc_id)")
                .doesNotContain("title ", "body ", "content ", "embedding ");
        assertThat(table(sql, "kb_knowledge_gap_topic_catalog_state"))
                .contains("id smallint primary key check (id = 1)", "revision bigint not null default 0 check (revision >= 0)");
        assertThat(table(sql, "kb_health_scan_candidate"))
                .contains("check (left_document_id < right_document_id)")
                .doesNotContain("similarity", "score ", "title ", "body ", "quote ");
    }

    @Test
    void everyNewPersistedColumnHasADatabaseComment() throws Exception {
        String sql = normalizedMigration();

        assertColumnComments(sql, "kb_knowledge_gap_topic",
                "id", "name", "enabled", "version", "created_by", "created_at", "updated_at");
        assertColumnComments(sql, "kb_knowledge_gap_topic_catalog_state", "id", "revision");
        assertColumnComments(sql, "kb_knowledge_gap",
                "space_id", "document_id", "current_topic_id", "topic_revision");
        assertColumnComments(sql, "kb_knowledge_gap_topic_history",
                "id", "gap_id", "revision", "from_topic_id", "to_topic_id", "actor_user_id", "occurred_at");
        assertColumnComments(sql, "kb_knowledge_gap_topic_command",
                "request_id", "actor_user_id", "operation", "topic_id", "expected_version", "input_digest",
                "result_topic_id", "result_version", "created_at");
        assertColumnComments(sql, "kb_knowledge_gap_classification_command",
                "request_id", "actor_user_id", "gap_id", "expected_topic_revision", "input_digest",
                "result_topic_id", "result_topic_revision", "changed", "created_at");
        assertColumnComments(sql, "kb_health_scan",
                "scan_id", "request_id", "initiator_user_id", "initiator_auth_epoch", "space_id",
                "embedding_profile_id", "embedding_epoch", "config_fingerprint", "min_cosine_similarity",
                "source_limit", "chunk_limit", "neighbors_per_source", "candidate_limit", "state",
                "result_current", "claim_token", "lease_owner", "lease_until", "attempts", "deadline_at",
                "created_at", "started_at", "finished_at");
        assertColumnComments(sql, "kb_health_scan_source",
                "scan_id", "space_id", "document_id", "version_id", "created_at");
        assertColumnComments(sql, "kb_health_scan_candidate",
                "scan_id", "space_id", "left_document_id", "left_version_id", "right_document_id",
                "right_version_id", "sort_order", "created_at");
    }

    @Test
    void newPermissionsAreGrantedOnlyByTheOneTimeMigration() throws Exception {
        String sql = normalizedMigration();

        assertThat(sql).contains(
                "insert into sys_role_permission (role_id, permission)",
                "('knowledge:gap:topic:manage'), ('knowledge:health:scan')",
                "where r.code = 'role_admin'",
                "on conflict (role_id, permission) do nothing")
                .doesNotContain("delete from sys_role_permission", "insert into kb_space_acl",
                        "insert into kb_document_acl");
    }

    private void assertColumnComments(String sql, String table, String... columns) {
        for (String column : columns) {
            Pattern comment = Pattern.compile("comment on column " + table + "\\." + column + " is '[^']+'");
            assertThat(comment.matcher(sql).find()).as(table + "." + column + " database comment").isTrue();
        }
    }

    private String normalizedMigration() throws Exception {
        return resource("/db/migration/V49__knowledge_health_radar_insights.sql")
                .replaceAll("--[^\\r\\n]*", "")
                .replaceAll("\\s+", " ")
                .toLowerCase(Locale.ROOT);
    }

    private static String table(String sql, String name) {
        int start = sql.indexOf("create table " + name + " (");
        int end = sql.indexOf(");", start);
        assertThat(start).as(name).isNotNegative();
        assertThat(end).as(name).isGreaterThan(start);
        return sql.substring(start, end);
    }

    private String resource(String path) throws Exception {
        try (var input = Objects.requireNonNull(getClass().getResourceAsStream(path))) {
            return new String(input.readAllBytes(), StandardCharsets.UTF_8);
        }
    }
}
