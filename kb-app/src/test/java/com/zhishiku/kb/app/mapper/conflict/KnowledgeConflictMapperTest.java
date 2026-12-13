package com.zhishiku.kb.app.mapper.conflict;

import com.zhishiku.kb.app.domain.conflict.ConflictFindingEntity;
import com.zhishiku.kb.app.domain.conflict.ConflictSourceEntity;
import com.zhishiku.kb.app.enums.conflict.ConflictCheckState;
import com.zhishiku.kb.app.enums.conflict.ConflictSnapshotState;
import com.zhishiku.kb.app.support.BoundValues;
import com.zhishiku.kb.app.support.MapperRowStub;
import com.zhishiku.kb.common.enums.conflict.ConflictApplicabilityKind;
import com.zhishiku.kb.common.enums.conflict.ConflictFindingType;
import com.zhishiku.kb.common.enums.conflict.ConflictSourceRole;
import org.junit.jupiter.api.Test;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/** 只构造 Mapper BoundSql 并核对参数绑定，不执行 SQL 或连接数据库。 */
class KnowledgeConflictMapperTest {
    private static final String NAMESPACE = "com.zhishiku.kb.app.mapper.conflict.KnowledgeConflictMapper.";

    @Test
    void ownerBoundQueriesRequireBothCheckIdentityAndOwner() throws Exception {
        var configuration = MapperRowStub.configuration("/mapper/conflict/KnowledgeConflictMapper.xml");
        var parameters = Map.of("checkId", 71L, "ownerUserId", 29L);
        var statement = configuration.getMappedStatement(NAMESPACE + "lockById");

        assertThat(statement.getBoundSql(parameters).getSql())
                .contains("id = ?", "owner_user_id = ?", "FOR UPDATE");
        assertThat(BoundValues.values(configuration, NAMESPACE + "lockById", parameters))
                .containsExactly(71L, 29L);
    }

    @Test
    void ownerExistsQueryNeverRevealsAnotherUsersCheck() throws Exception {
        var configuration = MapperRowStub.configuration("/mapper/conflict/KnowledgeConflictMapper.xml");
        var parameters = Map.of("checkId", 71L, "ownerUserId", 29L);
        var statement = configuration.getMappedStatement(NAMESPACE + "ownerExists");

        assertThat(statement.getBoundSql(parameters).getSql())
                .contains("SELECT EXISTS", "id = ?", "owner_user_id = ?");
        assertThat(BoundValues.values(configuration, NAMESPACE + "ownerExists", parameters))
                .containsExactly(71L, 29L);
    }

    @Test
    void createIdempotencyLockAndRequestLookupUseOnlyHashedRequestIdentity() throws Exception {
        var configuration = MapperRowStub.configuration("/mapper/conflict/KnowledgeConflictMapper.xml");
        var lock = configuration.getMappedStatement(NAMESPACE + "lockRequest");
        var lookup = configuration.getMappedStatement(NAMESPACE + "findByCreateRequest");

        assertThat(lock.getBoundSql(Map.of("key", "knowledge-conflict:create:abc")).getSql())
                .contains("pg_advisory_xact_lock", "hashtextextended");
        assertThat(lookup.getBoundSql(Map.of("requestHash", "a".repeat(64))).getSql())
                .contains("create_request_hash = ?").doesNotContain("AND owner_user_id = ?");
        assertThat(BoundValues.values(configuration, NAMESPACE + "findByCreateRequest",
                Map.of("requestHash", "a".repeat(64)))).containsExactly("a".repeat(64));
    }

    @Test
    void unavailableSourceBindingStoresStateWithoutInventingSnapshotDigests() throws Exception {
        var configuration = MapperRowStub.configuration("/mapper/conflict/KnowledgeConflictMapper.xml");
        var row = new ConflictSourceEntity();
        row.setCheckId(71L);
        row.setRole(ConflictSourceRole.REFERENCE);
        row.setOrdinal(0);
        row.setDocumentId(22L);
        row.setVersionId(202L);
        row.setSnapshotState(ConflictSnapshotState.MISSING);
        row.setApplicabilityRevision(0);
        row.setApplicabilityKind(ConflictApplicabilityKind.UNDECLARED);
        var parameters = Map.of("row", row);
        var statement = configuration.getMappedStatement(NAMESPACE + "insertSource");

        assertThat(statement.getBoundSql(parameters).getSql())
                .contains("snapshot_state", "structure_digest", "input_digest");
        assertThat(BoundValues.values(configuration, NAMESPACE + "insertSource", parameters))
                .contains(ConflictSnapshotState.MISSING, null, null, null);
    }

    @Test
    void allUnavailablePairsFinishCheckWithoutStartingAnExecution() throws Exception {
        var configuration = MapperRowStub.configuration("/mapper/conflict/KnowledgeConflictMapper.xml");
        var parameters = Map.of("checkId", 71L, "finishedAt", java.time.OffsetDateTime.now(),
                "contentExpiresAt", java.time.OffsetDateTime.now().plusDays(180));
        var statement = configuration.getMappedStatement(NAMESPACE + "finishUnavailableCheck");

        assertThat(statement.getBoundSql(parameters).getSql())
                .contains("status = 'INCOMPLETE'", "status = 'PENDING'", "NOT EXISTS", "'RUNNING'");
        assertThat(BoundValues.values(configuration, NAMESPACE + "finishUnavailableCheck", parameters))
                .hasSize(3);
    }

    @Test
    void preflightReadsPairsAndSourcesOnlyWithinTheOwnedCheck() throws Exception {
        var configuration = MapperRowStub.configuration("/mapper/conflict/KnowledgeConflictMapper.xml");
        var parameters = Map.of("checkId", 71L);
        var pairQuery = configuration.getMappedStatement(NAMESPACE + "pairs");
        var sourceQuery = configuration.getMappedStatement(NAMESPACE + "sources");

        assertThat(pairQuery.getBoundSql(parameters).getSql())
                .contains("FROM kb_conflict_pair", "WHERE check_id = ?");
        assertThat(sourceQuery.getBoundSql(parameters).getSql())
                .contains("snapshot_state", "FROM kb_conflict_source", "WHERE check_id = ?");
        assertThat(BoundValues.values(configuration, NAMESPACE + "pairs", parameters)).containsExactly(71L);
        assertThat(BoundValues.values(configuration, NAMESPACE + "sources", parameters)).containsExactly(71L);
    }

    @Test
    void candidateQueryRequiresCurrentPublishedEvidenceAndIndependentMainEditGrant() throws Exception {
        var configuration = MapperRowStub.configuration("/mapper/conflict/KnowledgeConflictMapper.xml");
        var parameters = Map.<String, Object>of("principalKeys", List.of("1:7"), "clearance", (short) 2,
                "requireEdit", true, "keywordPattern", "%policy%", "limit", 21);
        String sql = configuration.getMappedStatement(NAMESPACE + "candidates").getBoundSql(parameters).getSql();

        assertThat(sql).contains("v.publication_evidence IN ('PUBLISHED', 'OBSERVED_CURRENT')",
                        "permission = 'view'", "permission = 'edit'", "v.id = d.current_version_id",
                        "ORDER BY d.id DESC", "LIMIT ?")
                .doesNotContain("LEGACY_COMPAT");
    }

    @Test
    void referenceCandidateQueryDoesNotRequireEditPermission() throws Exception {
        var configuration = MapperRowStub.configuration("/mapper/conflict/KnowledgeConflictMapper.xml");
        var parameters = Map.<String, Object>of("principalKeys", List.of("1:7"), "clearance", (short) 2,
                "requireEdit", false, "limit", 21);
        String sql = configuration.getMappedStatement(NAMESPACE + "candidates").getBoundSql(parameters).getSql();

        assertThat(sql).contains("permission = 'view'", "v.publication_evidence IN ('PUBLISHED', 'OBSERVED_CURRENT')")
                .doesNotContain("permission = 'edit'");
    }

    @Test
    void fixedCandidateQueryUsesExactCurrentVersionAndRoleSpecificGrants() throws Exception {
        var configuration = MapperRowStub.configuration("/mapper/conflict/KnowledgeConflictMapper.xml");
        var mainParameters = Map.<String, Object>of("principalKeys", List.of("1:7"), "clearance", (short) 2,
                "requireEdit", true, "documentId", 9007199254740993L, "versionId", 9007199254740995L);
        String main = configuration.getMappedStatement(NAMESPACE + "candidateByIdentity")
                .getBoundSql(mainParameters).getSql();
        assertThat(main).contains("d.id = ?", "v.id = ?", "v.id = d.current_version_id", "permission = 'edit'")
                .doesNotContain("ORDER BY", "LIMIT");
        assertThat(BoundValues.values(configuration, NAMESPACE + "candidateByIdentity", mainParameters))
                .contains(9007199254740993L, 9007199254740995L);

        var referenceParameters = Map.<String, Object>of("principalKeys", List.of("1:7"), "clearance", (short) 2,
                "requireEdit", false, "documentId", 22L, "versionId", 33L);
        String reference = configuration.getMappedStatement(NAMESPACE + "candidateByIdentity")
                .getBoundSql(referenceParameters).getSql();
        assertThat(reference).contains("d.id = ?", "v.id = ?", "permission = 'view'")
                .doesNotContain("permission = 'edit'");
    }

    @Test
    void liveCommandReceiptRequiresOwnerAndUnexpiredPersonalContent() throws Exception {
        var configuration = MapperRowStub.configuration("/mapper/conflict/KnowledgeConflictMapper.xml");
        var parameters = Map.of("requestHash", "a".repeat(64), "ownerUserId", 29L);
        var statement = configuration.getMappedStatement(NAMESPACE + "liveCommandReceipt");

        assertThat(statement.getBoundSql(parameters).getSql())
                .contains("JOIN kb_conflict_check", "owner_user_id = ?", "content_expires_at", "clock_timestamp()");
        assertThat(BoundValues.values(configuration, NAMESPACE + "liveCommandReceipt", parameters))
                .containsExactly("a".repeat(64), 29L);
    }

    @Test
    void sendIntentIsAnAtomicOneTimeTransitionFromPendingToRunning() throws Exception {
        var configuration = MapperRowStub.configuration("/mapper/conflict/KnowledgeConflictMapper.xml");
        var parameters = Map.<String, Object>of("pairId", 81L, "generation", 3L,
                "sendIntentAt", OffsetDateTime.parse("2026-11-30T12:00:00Z"),
                "deadline", OffsetDateTime.parse("2026-11-30T12:01:00Z"));
        var statement = configuration.getMappedStatement(NAMESPACE + "recordSendIntent");

        assertThat(statement.getBoundSql(parameters).getSql())
                .contains("SET send_intent_at = ?", "status = 'RUNNING'", "id = ?", "generation = ?",
                        "status = 'PENDING'", "send_intent_at IS NULL");
        assertThat(BoundValues.values(configuration, NAMESPACE + "recordSendIntent", parameters))
                .containsExactly(parameters.get("sendIntentAt"), parameters.get("sendIntentAt"), parameters.get("deadline"), 81L, 3L);
    }

    @Test
    void internalExecutionLockDerivesOwnerAndEpochFromTheFixedCheckAndPair() throws Exception {
        var configuration = MapperRowStub.configuration("/mapper/conflict/KnowledgeConflictMapper.xml");
        var parameters = Map.of("checkId", 71L, "pairId", 81L);
        var statement = configuration.getMappedStatement(NAMESPACE + "lockForExecution");

        assertThat(statement.getBoundSql(parameters).getSql())
                .contains("JOIN kb_conflict_pair p ON p.check_id = c.id", "p.id = ?", "c.owner_user_id",
                        "c.owner_auth_epoch", "FOR UPDATE OF c");
        assertThat(BoundValues.values(configuration, NAMESPACE + "lockForExecution", parameters))
                .containsExactly(71L, 81L);
    }

    @Test
    void findingWriteBindsStructuredJsonAsJsonbWithoutInterpolatingText() throws Exception {
        var configuration = MapperRowStub.configuration("/mapper/conflict/KnowledgeConflictMapper.xml");
        var row = new ConflictFindingEntity();
        row.setPairId(82L);
        row.setOrdinal(0);
        row.setType(ConflictFindingType.AMOUNT);
        row.setSubject("住宿标准");
        row.setMainStatement("不超过500元");
        row.setReferenceStatement("不超过800元");
        row.setConditionsJson("[\"北京\"]");
        row.setReason("适用条件可能一致");
        row.setNeedsReviewJson("[]");
        row.setCreatedAt(OffsetDateTime.parse("2026-11-30T10:00:00+08:00"));
        var parameters = Map.of("row", row);
        var statement = configuration.getMappedStatement(NAMESPACE + "insertFinding");
        String sql = statement.getBoundSql(parameters).getSql();

        assertThat(sql).contains("CAST(? AS jsonb)").doesNotContain("住宿标准", "北京");
        assertThat(BoundValues.values(configuration, NAMESPACE + "insertFinding", parameters))
                .contains("[\"北京\"]", "[]", "适用条件可能一致");
    }

    @Test
    void settledContentDeletionChecksOwnerAndOutstandingSettlementRows() throws Exception {
        var configuration = MapperRowStub.configuration("/mapper/conflict/KnowledgeConflictMapper.xml");
        var parameters = Map.of("checkId", 71L, "ownerUserId", 29L);
        var statement = configuration.getMappedStatement(NAMESPACE + "deleteSettledContent");

        assertThat(statement.getBoundSql(parameters).getSql())
                .contains("owner_user_id = ?", "NOT EXISTS", "kb_conflict_pair", "kb_conflict_usage",
                        "SETTLED", "NOT_REQUIRED");
        assertThat(BoundValues.values(configuration, NAMESPACE + "deleteSettledContent", parameters))
                .containsExactly(71L, 29L);
    }

    @Test
    void checkStateUpdateKeepsOnlyExpectedTransitionBinding() throws Exception {
        var configuration = MapperRowStub.configuration("/mapper/conflict/KnowledgeConflictMapper.xml");
        var parameters = Map.of("checkId", 71L, "expectedState", ConflictCheckState.PENDING,
                "state", ConflictCheckState.RUNNING);
        var statement = configuration.getMappedStatement(NAMESPACE + "updateCheckState");

        assertThat(statement.getBoundSql(parameters).getSql())
                .contains("status = ?", "id = ?", "status IN ('PENDING', 'RUNNING')");
        assertThat(BoundValues.properties(configuration, NAMESPACE + "updateCheckState", parameters))
                .contains("state", "checkId", "expectedState");
    }

    @Test
    void lateUsageOnlyUpdatesUnconfirmedOriginalFact() throws Exception {
        var configuration = MapperRowStub.configuration("/mapper/conflict/KnowledgeConflictMapper.xml");
        var usageId = java.util.UUID.randomUUID();
        var parameters = Map.of("usageId", usageId, "usageStatus", "KNOWN", "promptTokens", 18000L,
                "completionTokens", 200L, "totalTokens", 18200L);
        var statement = configuration.getMappedStatement(NAMESPACE + "confirmLateUsage");
        assertThat(statement.getBoundSql(parameters).getSql()).contains("usage_status = 'UNKNOWN'",
                "execution_finalized_at IS NOT NULL", "settlement_status IN ('PENDING', 'RESERVED', 'REVIEW', 'SETTLED')");
        assertThat(BoundValues.values(configuration, NAMESPACE + "confirmLateUsage", parameters))
                .containsExactly("KNOWN", 18000L, 200L, 18200L, usageId);
    }

    @Test
    void recoveryQueriesBindTimeAndBoundedCursorsWithoutResendingIntent() throws Exception {
        var configuration = MapperRowStub.configuration("/mapper/conflict/KnowledgeConflictMapper.xml");
        var now = OffsetDateTime.parse("2026-12-01T12:00:00Z");
        assertThat(BoundValues.values(configuration, NAMESPACE + "expiredExecutions", Map.of("now", now, "afterId", 51L, "limit", 20)))
                .containsExactly(now, 51L, 20);
        var after = java.util.UUID.randomUUID();
        assertThat(BoundValues.values(configuration, NAMESPACE + "pendingSettlements", Map.of("after", after, "limit", 20)))
                .containsExactly(after, 20);
    }

    @Test
    void historyPaginationFiltersCurrentMainViewBeforeLimitAndUsesOriginalVersion() throws Exception {
        var configuration = MapperRowStub.configuration("/mapper/conflict/KnowledgeConflictMapper.xml");
        var parameters = Map.of("ownerUserId", 41L, "principalKeys", List.of("1:41"), "clearance", (short) 2, "beforeId", 90L, "limit", 21);
        var sql = configuration.getMappedStatement(NAMESPACE + "visibleChecks").getBoundSql(parameters).getSql();
        assertThat(sql).contains("v.id = original.version_id", "c.owner_user_id = ?", "permission = 'view'", "ORDER BY c.id DESC LIMIT ?")
                .doesNotContain("permission = 'edit'", "v.id = d.current_version_id");
        assertThat(BoundValues.values(configuration, NAMESPACE + "visibleChecks", parameters)).contains(41L, "1:41", (short) 2, 90L, 21);
    }
}
