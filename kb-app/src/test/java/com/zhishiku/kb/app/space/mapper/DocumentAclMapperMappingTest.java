package com.zhishiku.kb.app.space.mapper;

import com.zhishiku.kb.app.space.model.SpaceAclRecord;
import com.zhishiku.kb.app.support.MapperRowStub;
import org.junit.jupiter.api.Test;

import java.time.OffsetDateTime;
import java.util.HashMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class DocumentAclMapperMappingTest {

    @Test
    void listAndFindProjectionsUseCurrentOwningSpaceAndReviewState() throws Exception {
        var configuration = MapperRowStub.configuration("/mapper/DocumentAclMapper.xml");
        Map<String, Object> parameters = Map.of("documentId", 10L, "upcomingWindowDays", 30);
        var listSql = configuration.getMappedStatement(DocumentAclMapper.class.getName() + ".listAcl")
                .getBoundSql(parameters).getSql();
        var findParameters = Map.<String, Object>of("documentId", 10L, "principalType", (short) 2,
                "principalId", 5L, "permission", "view", "upcomingWindowDays", 30);
        var findSql = configuration.getMappedStatement(DocumentAclMapper.class.getName() + ".findAcl")
                .getBoundSql(findParameters).getSql();

        assertThat(listSql).contains("d.space_id", "a.expires_at", "a.review_due_at", "a.revision",
                "statement_timestamp()", "a.expires_at IS NOT NULL");
        assertThat(findSql).contains("d.space_id", "kb_document d", "d.status <> 'deleted'",
                "last_reviewed_at", "review_status");
    }

    @Test
    void limitedGrantReactivationAndDeadlineUpdateAreVersionedAndTimeGuarded() throws Exception {
        var configuration = MapperRowStub.configuration("/mapper/DocumentAclMapper.xml");
        OffsetDateTime expiresAt = OffsetDateTime.parse("2027-03-01T12:00:00Z");
        Map<String, Object> parameters = Map.of("documentId", 10L, "principalType", (short) 1,
                "principalId", 8L, "permission", "view", "expiresAt", expiresAt,
                "reviewCycleDays", 90, "expectedRevision", 3L);
        var grantSql = configuration.getMappedStatement(DocumentAclMapper.class.getName() + ".grantAclVersioned")
                .getBoundSql(parameters).getSql();
        var deadlineSql = configuration.getMappedStatement(DocumentAclMapper.class.getName() + ".changeAclDeadline")
                .getBoundSql(parameters).getSql();

        assertThat(grantSql).contains("kb_document_acl.revision + 1", "EXCLUDED.expires_at",
                "last_reviewed_at = NULL", "statement_timestamp()");
        assertThat(deadlineSql).contains("revision = revision + 1", "LEAST(review_due_at",
                "revision = ?", "kb_document_acl.doc_id", "d.status <> 'deleted'");
        assertThat(deadlineSql).doesNotContain("last_reviewed_at =");
    }

    @Test
    void documentAclProjectionMapsExpiryReviewAndSpaceOwner() throws Exception {
        var configuration = MapperRowStub.configuration("/mapper/DocumentAclMapper.xml");
        OffsetDateTime expiresAt = OffsetDateTime.parse("2027-02-01T12:00:00Z");
        OffsetDateTime reviewDueAt = OffsetDateTime.parse("2027-01-15T12:00:00Z");
        Map<String, Object> row = Map.ofEntries(Map.entry("id", 81L), Map.entry("space_id", 4L),
                Map.entry("principal_type", (short) 1), Map.entry("principal_id", 8L),
                Map.entry("permission", "view"), Map.entry("principal_key", "1:8"),
                Map.entry("principal_name", "用户"), Map.entry("expires_at", expiresAt),
                Map.entry("review_due_at", reviewDueAt), Map.entry("revision", 2L),
                Map.entry("active", true), Map.entry("review_status", "UPCOMING_REVIEW"));
        Map<String, Object> parameters = Map.of("documentId", 10L, "principalType", (short) 1,
                "principalId", 8L, "permission", "view", "upcomingWindowDays", 30);

        SpaceAclRecord record = MapperRowStub.readOne(configuration,
                DocumentAclMapper.class.getName() + ".findAcl", parameters, row, SpaceAclRecord.class);

        assertThat(record.getSpaceId()).isEqualTo(4L);
        assertThat(record.getExpiresAt()).isEqualTo(expiresAt);
        assertThat(record.getReviewDueAt()).isEqualTo(reviewDueAt);
        assertThat(record.getRevision()).isEqualTo(2L);
        assertThat(record.getActive()).isTrue();
        assertThat(record.getReviewStatus()).isEqualTo("UPCOMING_REVIEW");
    }

    @Test
    void revokeLockPinsTheCurrentDocumentAndAclGeneration() throws Exception {
        var configuration = MapperRowStub.configuration("/mapper/DocumentAclMapper.xml");
        var sql = configuration.getMappedStatement(DocumentAclMapper.class.getName() + ".lockAcl")
                .getBoundSql(Map.of("documentId", 10L, "principalType", (short) 1, "principalId", 8L,
                        "permission", "view", "upcomingWindowDays", 30)).getSql();

        assertThat(sql).contains("a.id", "a.revision", "a.expires_at", "a.review_due_at",
                "d.status <> 'deleted'", "FOR UPDATE OF a, d");
    }

    @Test
    void documentReviewEventBindsStableAclIdAndActionScope() throws Exception {
        var configuration = MapperRowStub.configuration("/mapper/DocumentAclMapper.xml");
        Map<String, Object> parameters = new HashMap<>();
        parameters.put("grantId", 81L);
        parameters.put("revision", 2L);
        parameters.put("actorUserId", 7L);
        parameters.put("operationScope", "DOC_ACL_DEADLINE_CHANGE");
        parameters.put("requestId", "document-deadline");
        parameters.put("action", "EXPIRY_CHANGED");
        parameters.put("beforeExpiresAt", null);
        parameters.put("afterExpiresAt", OffsetDateTime.parse("2027-02-01T12:00:00Z"));
        parameters.put("beforeReviewDueAt", OffsetDateTime.parse("2027-03-01T12:00:00Z"));
        parameters.put("afterReviewDueAt", OffsetDateTime.parse("2027-02-01T12:00:00Z"));

        var statement = configuration.getMappedStatement(
                DocumentAclMapper.class.getName() + ".appendAuthorizationReviewEvent");
        assertThat(statement.getBoundSql(parameters).getSql()).contains("'DOCUMENT_ACL'",
                "sys_authorization_review_event", "operation_scope", "source_revision", "statement_timestamp()");
        assertThat(statement.getBoundSql(parameters).getParameterMappings())
                .extracting(org.apache.ibatis.mapping.ParameterMapping::getProperty)
                .contains("grantId", "revision", "actorUserId", "operationScope", "requestId", "action",
                        "beforeExpiresAt", "afterExpiresAt", "beforeReviewDueAt", "afterReviewDueAt");
    }
}
