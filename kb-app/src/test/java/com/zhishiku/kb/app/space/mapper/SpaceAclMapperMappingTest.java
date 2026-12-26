package com.zhishiku.kb.app.space.mapper;

import com.zhishiku.kb.app.space.model.SpaceAclRecord;
import com.zhishiku.kb.app.support.MapperRowStub;
import org.apache.ibatis.session.Configuration;
import org.junit.jupiter.api.Test;

import java.time.OffsetDateTime;
import java.util.HashMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class SpaceAclMapperMappingTest {

    @Test
    void listProjectionIncludesExpiryReviewAndRevisionUsingDatabaseTime() throws Exception {
        Configuration configuration = configuration();
        Map<String, Object> parameters = Map.of("spaceId", 4L, "upcomingWindowDays", 30);
        var sql = configuration.getMappedStatement(SpaceMapper.class.getName() + ".listAcl")
                .getBoundSql(parameters).getSql();

        assertThat(sql).contains("a.expires_at", "a.review_due_at", "a.last_reviewed_at", "a.revision",
                "statement_timestamp()", "UPCOMING_REVIEW");
        assertThat(sql).contains("a.expires_at IS NOT NULL AND a.expires_at <=");
    }

    @Test
    void grantAndDeadlineSqlRecheckExpiryAtWriteAndKeepReviewHistory() throws Exception {
        Configuration configuration = configuration();
        OffsetDateTime expiresAt = OffsetDateTime.parse("2027-01-15T12:00:00Z");
        Map<String, Object> parameters = Map.of("spaceId", 4L, "principalType", (short) 1, "principalId", 9L,
                "permission", "view", "expiresAt", expiresAt, "reviewCycleDays", 90,
                "expectedRevision", 2L);
        var grantSql = configuration.getMappedStatement(SpaceMapper.class.getName() + ".grantAclVersioned")
                .getBoundSql(parameters).getSql();
        var deadlineSql = configuration.getMappedStatement(SpaceMapper.class.getName() + ".changeAclDeadline")
                .getBoundSql(parameters).getSql();

        assertThat(grantSql).contains("ON CONFLICT", "statement_timestamp()", "EXCLUDED.expires_at",
                "revision = kb_space_acl.revision + 1");
        assertThat(grantSql).contains("WHERE ? IS NULL", "OR ? > statement_timestamp()");
        assertThat(deadlineSql).contains("revision = revision + 1", "LEAST(review_due_at",
                "statement_timestamp()", "revision = ?");
        assertThat(deadlineSql).doesNotContain("last_reviewed_at =", "review_due_at = statement_timestamp()");
    }

    @Test
    void aclRowMapsDeadlineReviewAndCurrentStatusWithoutDroppingHistory() throws Exception {
        Configuration configuration = configuration();
        OffsetDateTime expiresAt = OffsetDateTime.parse("2027-01-15T12:00:00Z");
        OffsetDateTime reviewDueAt = OffsetDateTime.parse("2027-01-10T12:00:00Z");
        OffsetDateTime lastReviewedAt = OffsetDateTime.parse("2026-12-20T12:00:00Z");
        Map<String, Object> row = Map.ofEntries(Map.entry("id", 71L), Map.entry("space_id", 4L),
                Map.entry("principal_type", (short) 1), Map.entry("principal_id", 9L),
                Map.entry("permission", "view"), Map.entry("principal_key", "1:9"),
                Map.entry("principal_name", "用户"), Map.entry("expires_at", expiresAt),
                Map.entry("review_due_at", reviewDueAt), Map.entry("last_reviewed_at", lastReviewedAt),
                Map.entry("revision", 3L), Map.entry("active", true),
                Map.entry("review_status", "UPCOMING_REVIEW"));
        Map<String, Object> parameters = Map.of("spaceId", 4L, "principalType", (short) 1, "principalId", 9L,
                "permission", "view", "upcomingWindowDays", 30);

        SpaceAclRecord record = MapperRowStub.readOne(configuration,
                SpaceMapper.class.getName() + ".findAcl", parameters, row, SpaceAclRecord.class);

        assertThat(record.getExpiresAt()).isEqualTo(expiresAt);
        assertThat(record.getReviewDueAt()).isEqualTo(reviewDueAt);
        assertThat(record.getLastReviewedAt()).isEqualTo(lastReviewedAt);
        assertThat(record.getRevision()).isEqualTo(3L);
        assertThat(record.getActive()).isTrue();
        assertThat(record.getReviewStatus()).isEqualTo("UPCOMING_REVIEW");
    }

    @Test
    void revokeLockCapturesStableGrantIdRevisionAndReviewFactsBeforeDeletion() throws Exception {
        Configuration configuration = configuration();
        var sql = configuration.getMappedStatement(SpaceMapper.class.getName() + ".lockAcl")
                .getBoundSql(Map.of("spaceId", 4L, "principalType", (short) 1, "principalId", 9L,
                        "permission", "view", "upcomingWindowDays", 30)).getSql();

        assertThat(sql).contains("a.id", "a.revision", "a.expires_at", "a.review_due_at",
                "a.last_reviewed_at", "FOR UPDATE OF a");
    }

    @Test
    void reviewEventInsertBindsSourceGenerationAndBeforeAfterFacts() throws Exception {
        Configuration configuration = configuration();
        Map<String, Object> parameters = new HashMap<>();
        parameters.put("grantId", 71L);
        parameters.put("revision", 4L);
        parameters.put("actorUserId", 9L);
        parameters.put("operationScope", "SPACE_ACL_DEADLINE_CHANGE");
        parameters.put("requestId", "deadline-request");
        parameters.put("action", "EXPIRY_CHANGED");
        parameters.put("beforeExpiresAt", null);
        parameters.put("afterExpiresAt", OffsetDateTime.parse("2027-01-15T12:00:00Z"));
        parameters.put("beforeReviewDueAt", OffsetDateTime.parse("2027-02-01T12:00:00Z"));
        parameters.put("afterReviewDueAt", OffsetDateTime.parse("2027-01-15T12:00:00Z"));

        var sql = configuration.getMappedStatement(SpaceMapper.class.getName() + ".appendAuthorizationReviewEvent")
                .getBoundSql(parameters).getSql();

        assertThat(sql).contains("sys_authorization_review_event", "source_grant_id", "source_revision",
                "operation_scope", "request_id", "action", "statement_timestamp()",
                "before_expires_at", "after_review_due_at");
        assertThat(configuration.getMappedStatement(SpaceMapper.class.getName() + ".appendAuthorizationReviewEvent")
                .getBoundSql(parameters).getParameterMappings())
                .extracting(org.apache.ibatis.mapping.ParameterMapping::getProperty)
                .contains("grantId", "revision", "actorUserId", "operationScope", "requestId", "action",
                        "beforeExpiresAt", "afterExpiresAt", "beforeReviewDueAt", "afterReviewDueAt");
    }

    private static Configuration configuration() throws Exception {
        return MapperRowStub.configuration("/mapper/SpaceMapper.xml");
    }
}
