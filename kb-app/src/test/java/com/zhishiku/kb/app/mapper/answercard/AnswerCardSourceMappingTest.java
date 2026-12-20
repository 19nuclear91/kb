package com.zhishiku.kb.app.mapper.answercard;

import com.zhishiku.kb.app.domain.answercard.AnswerCard;
import com.zhishiku.kb.app.domain.answercard.AnswerCardImpactAction;
import com.zhishiku.kb.app.domain.dto.answercard.AnswerCardImpactRows;
import com.zhishiku.kb.app.domain.dto.answercard.AnswerCardImpactWork;
import com.zhishiku.kb.app.domain.dto.answercard.AnswerCardSourceFact;
import com.zhishiku.kb.app.domain.dto.answercard.AnswerCardSourceKey;
import com.zhishiku.kb.app.support.MapperRowStub;
import org.apache.ibatis.builder.xml.XMLMapperBuilder;
import org.apache.ibatis.session.Configuration;
import org.junit.jupiter.api.Test;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class AnswerCardSourceMappingTest {
    @Test
    void dateRevisionZeroAndHistoricalPublishedVersionMapWithoutInventingCurrentIdentity() throws Exception {
        var configuration = configuration();
        var row = new LinkedHashMap<String, Object>();
        row.put("document_id", 9007199254740993L);
        row.put("version_id", 9007199254740994L);
        row.put("space_id", 9L);
        row.put("title", "可读旧发布依据");
        row.put("version_no", 1);
        row.put("current_version_id", 9007199254740995L);
        row.put("applicability_version", 0L);
        row.put("effective_from", null);
        row.put("until_kind", "UNDECLARED");
        row.put("effective_until", null);
        var params = Map.<String, Object>of("sources", List.of(new AnswerCardSourceKey(9007199254740993L, 9007199254740994L, 0)),
                "spaceIds", List.of(9L), "principalKeys", List.of("1:7"), "clearance", (short) 2);
        var result = MapperRowStub.readOne(configuration, AnswerCardSourceMapper.class.getName() + ".facts", params, row, AnswerCardSourceFact.class);
        assertThat(result.applicabilityVersion()).isZero();
        assertThat(result.effectiveFrom()).isNull();
        assertThat(result.versionId()).isEqualTo(9007199254740994L);
        assertThat(result.currentVersionId()).isEqualTo(9007199254740995L);
        row.put("applicability_version", 2L);
        row.put("effective_from", LocalDate.of(2027, 1, 1));
        row.put("until_kind", "DATE");
        row.put("effective_until", LocalDate.of(2027, 12, 31));
        result = MapperRowStub.readOne(configuration, AnswerCardSourceMapper.class.getName() + ".facts", params, row, AnswerCardSourceFact.class);
        assertThat(result.applicabilityVersion()).isEqualTo(2);
        assertThat(result.effectiveUntil()).isEqualTo(LocalDate.of(2027, 12, 31));
    }

    @Test
    void draftCardMappingKeepsNullablePublishedPointerAndExactConcurrencyVersion() throws Exception {
        var configuration = configuration();
        var row = new LinkedHashMap<String, Object>();
        row.put("id", 9007199254740993L);
        row.put("space_id", 9L);
        row.put("card_version", 9007199254740994L);
        row.put("published_revision_id", null);
        row.put("active_branch_id", 5L);
        row.put("created_at", OffsetDateTime.parse("2026-11-26T10:00:00+08:00"));
        var result = MapperRowStub.readOne(configuration, AnswerCardMapper.class.getName() + ".card", Map.of("id", 9007199254740993L), row, AnswerCard.class);
        assertThat(result.publishedRevisionId()).isNull();
        assertThat(result.cardVersion()).isEqualTo(9007199254740994L);
        assertThat(result.activeBranchId()).isEqualTo(5);
    }

    @Test
    void impactActionMappingRetainsExactRevisionAndSourcePosition() throws Exception {
        var configuration = configuration();
        var row = new LinkedHashMap<String, Object>();
        row.put("card_id", 9007199254740993L);
        row.put("card_version", 9007199254740994L);
        row.put("base_revision_id", 9007199254740995L);
        row.put("branch_id", 9007199254740996L);
        row.put("revision_id", 9007199254740997L);
        row.put("review_id", 9007199254740998L);
        row.put("kind", "APPROVED");
        row.put("responsible_id", 7L);
        row.put("source_cut", 31L);
        row.put("occurred_at", OffsetDateTime.parse("2026-12-19T12:00:00+08:00"));
        var result = MapperRowStub.readOne(configuration, AnswerCardMapper.class.getName() + ".impactActions",
                Map.of("cardId", 1L), row, AnswerCardImpactAction.class);
        assertThat(result.cardId()).isEqualTo(9007199254740993L);
        assertThat(result.baseRevisionId()).isEqualTo(9007199254740995L);
        assertThat(result.sourceCut()).isEqualTo(31L);
        var actionParameters = new LinkedHashMap<String, Object>();
        actionParameters.put("cardId", 9007199254740993L);
        actionParameters.put("cardVersion", 9007199254740994L);
        actionParameters.put("actionId", 9007199254740995L);
        actionParameters.put("baseRevisionId", 9007199254740996L);
        actionParameters.put("tenure", 9007199254740997L);
        actionParameters.put("revisionId", 9007199254740998L);
        actionParameters.put("reviewId", 9007199254740999L);
        actionParameters.put("responsibleId", 8L);
        actionParameters.put("upperCut", 31L);
        actionParameters.put("completedAt", OffsetDateTime.parse("2026-12-19T12:00:00+08:00"));
        for (String statement : List.of("impactActionId", "recordImpactActionHistory", "advanceImpactTenure", "completeImpactTask")) {
            assertThat(configuration.getMappedStatement(AnswerCardMapper.class.getName() + "." + statement)
                    .getBoundSql(actionParameters).getParameterMappings()).isNotNull();
        }
    }

    @Test
    void impactQueryBuildsAuthorizedStatementsAndMapsExactTaskIds() throws Exception {
        var configuration = configuration();
        var parameters = new LinkedHashMap<String, Object>();
        parameters.put("actor", 7L);
        parameters.put("spaceId", null);
        parameters.put("status", null);
        parameters.put("documentId", 9L);
        parameters.put("versionId", 11L);
        parameters.put("taskId", 13L);
        parameters.put("afterId", null);
        parameters.put("afterPosition", null);
        parameters.put("limit", 21);
        for (String statement : List.of("mine", "documents", "task", "sources", "changes", "history",
                "documentCounts", "documentCoverage", "initialization")) {
            assertThat(configuration.getMappedStatement(AnswerCardImpactQueryMapper.class.getName() + "." + statement)
                    .getBoundSql(parameters).getParameterMappings()).isNotNull();
        }
        var changeRow = new LinkedHashMap<String, Object>();
        changeRow.put("change_id", 9007199254741001L);
        changeRow.put("cursor_position", 9007199254741003L);
        changeRow.put("document_id", 9007199254741005L);
        changeRow.put("change_type", "PUBLICATION");
        changeRow.put("event_at", OffsetDateTime.parse("2026-12-18T12:00:00+08:00"));
        changeRow.put("recorded_at", OffsetDateTime.parse("2026-12-19T12:00:00+08:00"));
        changeRow.put("base_version_id", 9007199254741007L);
        changeRow.put("target_version_id", 9007199254741009L);
        changeRow.put("base_applicability_version", 0L);
        changeRow.put("target_applicability_version", 1L);
        changeRow.put("initialized", false);
        var change = MapperRowStub.readOne(configuration,
                AnswerCardImpactQueryMapper.class.getName() + ".changes", parameters, changeRow,
                AnswerCardImpactRows.Change.class);
        assertThat(change.cursorPosition()).isEqualTo(9007199254741003L);
        var row = new LinkedHashMap<String, Object>();
        row.put("task_id", 9007199254740993L);
        row.put("card_id", 9007199254740995L);
        row.put("space_id", 9L);
        row.put("question", "核对标准答案依据");
        row.put("status", "PENDING");
        row.put("base_revision_id", 9007199254740997L);
        row.put("change_count", 2);
        row.put("first_impact_at", OffsetDateTime.parse("2026-12-18T12:00:00+08:00"));
        row.put("last_impact_at", OffsetDateTime.parse("2026-12-19T12:00:00+08:00"));
        row.put("initialized", false);
        row.put("created_at", OffsetDateTime.parse("2026-12-19T12:01:00+08:00"));
        row.put("blocker", null);
        row.put("completed_revision_id", null);
        row.put("completed_round_no", null);
        row.put("completed_at", null);
        row.put("review_source_changed", true);
        row.put("responsible_id", null);
        row.put("responsible_name", null);
        row.put("completed_availability", null);
        row.put("matched_change_types", "");
        var result = MapperRowStub.readOne(configuration, AnswerCardImpactQueryMapper.class.getName() + ".mine",
                parameters, row, AnswerCardImpactRows.Task.class);
        assertThat(result.taskId()).isEqualTo(9007199254740993L);
        assertThat(result.baseRevisionId()).isEqualTo(9007199254740997L);
        assertThat(result.status()).isEqualTo("PENDING");
        assertThat(result.reviewSourceChanged()).isTrue();
        row.put("responsible_id", 9007199254740999L);
        row.put("responsible_name", "林老师");
        var detail = MapperRowStub.readOne(configuration, AnswerCardImpactQueryMapper.class.getName() + ".task",
                parameters, row, AnswerCardImpactRows.Task.class);
        assertThat(detail.responsibleId()).isEqualTo(9007199254740999L);
        assertThat(detail.responsibleName()).isEqualTo("林老师");
    }

    @Test
    void impactWorkMapperBindsLeaseCandidateMergeAndRecoveryStatements() throws Exception {
        var configuration = configuration();
        var event = new AnswerCardImpactWork.Event(31L, 7L, 19L, 23L, 2L, "PUBLICATION",
                OffsetDateTime.parse("2026-12-19T12:00:00+08:00"));
        var parameters = new LinkedHashMap<String, Object>();
        parameters.put("owner", "impact-test");
        parameters.put("limit", 10);
        parameters.put("leaseSeconds", 60);
        parameters.put("workId", 5L);
        parameters.put("cardId", 9007199254740993L);
        parameters.put("baseRevisionId", 9007199254740995L);
        parameters.put("eventPosition", 31L);
        parameters.put("claimToken", 2L);
        parameters.put("afterRevisionId", 0L);
        parameters.put("finished", false);
        parameters.put("delaySeconds", 30);
        parameters.put("intervalSeconds", 300);
        parameters.put("deliveryId", java.util.UUID.fromString("6f2dfc1b-6c0d-4bf8-9a04-6d001da7d7a4"));
        parameters.put("event", event);
        var mapper = AnswerCardImpactWorkMapper.class.getName();
        for (String statement : List.of("discoverBootstrap", "claimBootstrap", "lockBootstrapClaim", "initializeCard", "summarizeBootstrap",
                "finishBootstrapCard", "lockBootstrapState", "advanceBootstrapPhase", "failBootstrapDiscovery", "failBootstrapSummary",
                "releaseBootstrap", "postponeBootstrap",
                "claimDeliveries", "lockDeliveryTarget", "dispatchDelivery", "postponeDelivery", "qualificationCandidates", "refreshBlocker", "queueReview",
                "registerReassignmentBatch", "backlog",
                "claim", "lockClaim", "event", "candidates", "merge", "advance", "release", "postpone")) {
            assertThat(configuration.getMappedStatement(mapper + "." + statement).getBoundSql(parameters)
                    .getParameterMappings()).isNotNull();
        }
        var row = new LinkedHashMap<String, Object>();
        row.put("work_id", 9007199254740993L);
        row.put("event_position", 31L);
        row.put("after_revision_id", 9007199254740995L);
        row.put("claim_token", 7L);
        row.put("attempts", 2);
        row.put("takeover", true);
        var claim = MapperRowStub.readOne(configuration, mapper + ".claim", parameters, row,
                AnswerCardImpactWork.Claim.class);
        assertThat(claim.workId()).isEqualTo(9007199254740993L);
        assertThat(claim.afterRevisionId()).isEqualTo(9007199254740995L);
        assertThat(claim.takeover()).isTrue();
    }

    @Test
    void backlogMapsDiscoveryAndFailureCategoriesWithoutLosingLargeCounts() throws Exception {
        var row = new LinkedHashMap<String, Object>();
        row.put("events", 13L);
        row.put("bootstrap_cards", 10L);
        row.put("deliveries", 8L);
        row.put("undiscovered", 9007199254740993L);
        row.put("discovery_failures", 1L);
        row.put("analysis_failures", 2L);
        row.put("card_check_failures", 3L);
        row.put("summary_failures", 0L);
        row.put("delivery_failures", 4L);
        row.put("takeovers", 5L);
        row.put("oldest_seconds", 10.5);
        row.put("sampled_at", OffsetDateTime.parse("2026-12-19T12:00:00+08:00"));
        var result = MapperRowStub.readOne(configuration(), AnswerCardImpactWorkMapper.class.getName() + ".backlog",
                Map.of(), row, AnswerCardImpactWork.Backlog.class);
        assertThat(result.undiscovered()).isEqualTo(9007199254740993L);
        assertThat(result.failed()).isEqualTo(10);
        assertThat(result.analysisFailures()).isEqualTo(2);
        assertThat(result.deliveryFailures()).isEqualTo(4);
        assertThat(result.oldestSeconds()).isEqualTo(10.5);
    }

    @Test
    void initializationFailureProjectionMapsFixedCategoriesAndExactCounts() throws Exception {
        var configuration = configuration();
        var row = new LinkedHashMap<String, Object>();
        row.put("phase", "SCANNING");
        row.put("cut", 31L);
        row.put("ceiling", 9007199254740999L);
        row.put("cursor_id", 9007199254740995L);
        row.put("checked_count", 9007199254740993L);
        row.put("unresolved_failures", 4L);
        row.put("discovery_failures", 1L);
        row.put("card_check_failures", 3L);
        row.put("summary_failures", 0L);
        row.put("progressed_at", OffsetDateTime.parse("2026-12-19T12:00:00+08:00"));

        var result = MapperRowStub.readOne(configuration,
                AnswerCardImpactQueryMapper.class.getName() + ".initialization", Map.of(), row,
                AnswerCardImpactRows.Initialization.class);

        assertThat(result.checkedCount()).isEqualTo(9007199254740993L);
        assertThat(result.unresolvedFailures()).isEqualTo(4);
        assertThat(result.discoveryFailures()).isEqualTo(1);
        assertThat(result.cardCheckFailures()).isEqualTo(3);
        assertThat(result.summaryFailures()).isZero();
    }

    @Test
    void blockerRefreshBindsTheCardAndPublishedRevisionWithoutDatabase() throws Exception {
        var configuration = configuration();
        var parameters = new LinkedHashMap<String, Object>();
        parameters.put("cardId", 9007199254740993L);
        parameters.put("baseRevisionId", 9007199254740995L);
        parameters.put("limit", 50);
        var bound = configuration.getMappedStatement(AnswerCardImpactWorkMapper.class.getName() + ".refreshBlocker")
                .getBoundSql(parameters);

        assertThat(bound.getParameterMappings()).extracting(mapping -> parameters.get(mapping.getProperty()))
                .containsExactly(9007199254740993L, 9007199254740995L);
    }

    private Configuration configuration() throws Exception {
        var configuration = new Configuration();
        configuration.setMapUnderscoreToCamelCase(true);
        for (String resource : List.of("AuthorizationRules.xml", "DocumentMapper.xml", "DocumentReviewEligibilityMapper.xml",
                "answercard/AnswerCardSourceMapper.xml", "answercard/AnswerCardMapper.xml", "answercard/AnswerCardQueryMapper.xml",
                "answercard/AnswerCardImpactQueryMapper.xml", "answercard/AnswerCardImpactWorkMapper.xml")) {
            try (var input = getClass().getResourceAsStream("/mapper/" + resource)) {
                new XMLMapperBuilder(input, configuration, resource, configuration.getSqlFragments()).parse();
            }
        }
        return configuration;
    }
}
