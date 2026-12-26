package com.zhishiku.kb.app.audit.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.zhishiku.kb.app.audit.model.AuditQueryViews.Change;
import com.zhishiku.kb.app.auth.model.IdentityAuditRecord;
import com.zhishiku.kb.app.auth.service.AuditScope;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class AuditSummaryProjectorTest {
    @Test
    void answerCardAuditRejectsPrivateOrMalformedFieldsWithoutReturningAnyContent() {
        var projector = new AuditSummaryProjector();
        for (String raw : List.of("{\"answer\":\"private\"}", "{\"reason\":\"private\"}",
                "{\"sources\":[1,2]}", "{\"state\":\"private\"}", "{\"changedFields\":[\"private\"]}")) {
            var detail = projector.detail(row("ANSWER_CARD_SAVE", "{}", raw));
            assertThat(detail.summaryAvailable()).isFalse();
            assertThat(detail.changes()).isEmpty();
        }
    }

    @Test
    void eachRegisteredScopeAcceptsProductionShapeAndDropsFreeTextAndUnknownNesting() throws Exception {
        var projector = new AuditSummaryProjector();
        for (AuditScope scope : AuditScope.values()) {
            String after = switch (scope) {
                case KNOWLEDGE_CONFLICT_REVIEW -> "{}";
                case AUTH_LOGIN_SUCCESS, AUTH_LOGIN_FAILURE ->
                        "{\"username\":\"attempted\",\"token\":\"private-token\"}";
                case SSO_LOGIN -> "{\"platform\":\"feishu\",\"resultCode\":\"OK\",\"subject\":\"private-subject\"}";
                case SSO_BIND -> "{\"platform\":\"wecom\",\"resultCode\":\"ALREADY_BOUND\",\"bound\":true}";
                case USER_CREATE ->
                        "{\"username\":\"private-name\",\"departmentId\":2,\"clearanceLevel\":4,\"enabled\":true," +
                                "\"version\":0,\"mustChangePassword\":true}";
                case USER_MOVE_DEPARTMENT, USER_ENABLE, USER_DISABLE ->
                        "{\"departmentId\":2,\"enabled\":true,\"version\":1}";
                case USER_LIFECYCLE_RESTRICT, USER_LIFECYCLE_RESTORE ->
                        "{\"manualEnabled\":true,\"enabled\":false,\"authEpoch\":2,\"employeeId\":\"private-id\"}";
                case USER_CLEARANCE_CHANGE -> "{\"clearanceLevel\":4,\"version\":2}";
                case USER_LIFECYCLE_MAPPING -> "{\"managed\":true,\"mappingVersion\":0,\"enabled\":false}";
                case LIFECYCLE_EVENT_RETRY -> "{\"conflicted\":false,\"restricted\":0,\"review\":0,\"unmapped\":1}";
                case USER_EMERGENCY_CHANGE -> "{\"registered\":true,\"mappingVersion\":0,\"replacedUserId\":null}";
                case USER_PASSWORD_CHANGE, USER_PASSWORD_RESET ->
                        "{\"mustChangePassword\":true,\"password\":\"private-password\"}";
                case USER_ROLE_ASSIGN -> "{\"roleId\":3,\"roleCode\":\"private-code\",\"created\":true,"
                        + "\"grantId\":44,\"revision\":1,\"expiresAt\":null,"
                        + "\"reviewDueAt\":\"2027-02-01T12:00:00Z\",\"lastReviewedAt\":null,"
                        + "\"active\":true,\"reviewStatus\":\"PENDING\",\"requestedExpiresAt\":null,"
                        + "\"requestedReviewCycleDays\":365}";
                case USER_ROLE_DEADLINE_CHANGE -> "{\"roleId\":3,\"grantId\":44,\"expectedRevision\":1,"
                        + "\"revision\":2,\"requestedExpiresAt\":\"2027-02-01T12:00:00Z\","
                        + "\"expiresAt\":\"2027-02-01T12:00:00Z\",\"reviewDueAt\":\"2027-02-01T12:00:00Z\","
                        + "\"lastReviewedAt\":null,\"active\":false,\"reviewStatus\":\"EXPIRED\","
                        + "\"changed\":true}";
                case USER_ROLE_REVOKE -> "{\"roleId\":3,\"bound\":false}";
                case AUTHORIZATION_REVIEW_DECISION -> """
                        {"authorizationType":"SPACE_ACL","grantId":44,"revision":2,"spaceId":2,
                         "documentId":null,"userId":null,"roleId":null,"principalType":"USER",
                         "principalId":3,"permission":"view","expiresAt":null,
                         "reviewDueAt":"2027-02-01T12:00:00Z","lastReviewedAt":"2026-12-26T12:00:00Z",
                         "authorizationStatus":"ACTIVE","reviewStatus":"CONFIRMED",
                         "action":"CONFIRMED","expectedRevision":1,"reviewCycleDays":180,
                         "title":"private-title","reason":"private-reason"}
                        """;
                case ROLE_CREATE, ROLE_RENAME, ROLE_DELETE ->
                        "{\"roleId\":3,\"code\":\"private-code\",\"name\":\"private-name\"," +
                                "\"permissions\":[\"private-permission\"]}";
                case ROLE_PERMISSION_GRANT, ROLE_PERMISSION_REVOKE ->
                        "{\"permission\":\"audit:read\",\"permissions\":[\"private-permission\"]}";
                case EXTERNAL_BIND, EXTERNAL_UNBIND ->
                        "{\"provider\":\"private-provider\",\"subject\":\"private-subject\"}";
                case DEPARTMENT_CREATE, DEPARTMENT_RENAME, DEPARTMENT_MOVE, DEPARTMENT_ENABLE, DEPARTMENT_DISABLE ->
                        "{\"parentId\":2,\"enabled\":true,\"version\":1,\"name\":\"private-name\"}";
                case SPACE_CREATE, SPACE_UPDATE, SPACE_ARCHIVE, SPACE_UNARCHIVE, SPACE_DELETE ->
                        "{\"archived\":true,\"version\":1,\"name\":\"private-name\"}";
                case SPACE_PUBLICATION_POLICY -> "{\"publicationPolicy\":\"REVIEW_REQUIRED\",\"version\":1}";
                case SPACE_ACL_GRANT, SPACE_ACL_REVOKE ->
                        "{\"spaceId\":2,\"principalKey\":\"1:3\",\"permission\":\"manage\"}";
                case SPACE_ACL_DEADLINE_CHANGE -> "{\"result\":{\"acl\":{\"spaceId\":2,\"principalKey\":\"1:3\",\"permission\":\"view\",\"expiresAt\":\"2027-02-01T12:00:00Z\",\"reviewDueAt\":\"2027-02-01T12:00:00Z\",\"lastReviewedAt\":null,\"revision\":2,\"active\":true,\"reviewStatus\":\"UPCOMING_REVIEW\"}}}";
                case SPACE_ACL_BATCH_GRANT ->
                        "{\"spaceId\":2,\"grantedCount\":3,\"alreadyGrantedCount\":1,\"clearanceBlockedPrincipalCount\":1," +
                                "\"expiresAt\":null,\"reviewCycleDays\":365," +
                                "\"items\":[{\"principalType\":\"USER\",\"principalId\":3,\"permission\":\"view\",\"alreadyGranted\":true}]}";
                case SPACE_ACL_BATCH_REVOKE ->
                        "{\"spaceId\":2,\"removedCount\":1,\"absentCount\":0," +
                                "\"items\":[{\"principalType\":\"USER\",\"principalId\":3,\"permission\":\"view\",\"removed\":true}]}";
                case DOC_ACL_GRANT, DOC_ACL_REVOKE ->
                        "{\"documentId\":2,\"principalKey\":\"3:3\",\"permission\":\"view\"}";
                case DOC_ACL_DEADLINE_CHANGE -> "{\"documentId\":2,\"result\":{\"acl\":{\"spaceId\":3,\"principalKey\":\"3:3\",\"permission\":\"view\",\"expiresAt\":\"2027-02-01T12:00:00Z\",\"reviewDueAt\":\"2027-02-01T12:00:00Z\",\"lastReviewedAt\":null,\"revision\":2,\"active\":true,\"reviewStatus\":\"UPCOMING_REVIEW\"}}}";
                case DOCUMENT_RELOCATE ->
                        "{\"spaceId\":2,\"clearedExceptionCount\":4,\"clearanceBlockedPrincipalCount\":2," +
                                "\"clearedExceptions\":[\"private-name\"]}";
                case DOCUMENT_ADMIN_DELETE ->
                        "{\"documentId\":10,\"spaceId\":2,\"spaceArchived\":false,\"title\":\"private-title\"," +
                                "\"fileName\":\"private-file\",\"objectKey\":\"documents/private-key\"}";
                case DOCUMENT_SECURITY_LEVEL_CHANGE ->
                        "{\"securityLevel\":4,\"securityVersion\":1,\"expectedSecurityVersion\":0," +
                                "\"title\":\"private-title\"}";
                case DOCUMENT_METADATA_UPDATE, DOCUMENT_METADATA_SUGGESTION_APPLY ->
                        "{\"categoryId\":null,\"tagIds\":[1,2],\"metadataVersion\":1,\"changedFields\":[\"title\"],\"title\":\"private-title\"}";
                case DOCUMENT_APPLICABILITY_UPDATE ->
                        "{\"documentId\":2,\"versionId\":3,\"effectiveFrom\":null,\"untilKind\":\"DATE\",\"effectiveUntil\":\"2026-12-31\","
                                + "\"applicabilityVersion\":1,\"visibleToReaders\":true,\"reasonProvided\":true,\"reason\":\"private-reason\"}";
                case DOCUMENT_CHANGE_NOTE_UPDATE ->
                        "{\"documentId\":2,\"versionId\":3,\"baseVersionId\":1,\"hasNote\":true,\"noteVersion\":1,"
                                + "\"visibleToReaders\":true,\"reasonProvided\":false,\"text\":\"private-text\"}";
                case DOCUMENT_STEWARDSHIP_UPDATE, DOCUMENT_STEWARDSHIP_CONFIRM ->
                        "{\"responsibleUserId\":7,\"cycleMonths\":3,\"lastConfirmedOn\":\"2026-11-30\",\"dueDate\":\"2027-02-28\","
                                + "\"stewardshipVersion\":1,\"displayName\":\"private-name\"}";
                case DOCUMENT_CATEGORY_CREATE, DOCUMENT_CATEGORY_UPDATE, DOCUMENT_CATEGORY_DELETE ->
                        "{\"categoryId\":1,\"spaceId\":2,\"parentId\":null,\"sortOrder\":0,\"treeVersion\":1,\"nameChanged\":true,\"name\":\"private-name\"}";
                case DOCUMENT_TAG_CREATE, DOCUMENT_TAG_UPDATE ->
                        "{\"tagId\":1,\"version\":0,\"enabled\":true,\"nameChanged\":true,\"name\":\"private-name\"}";
                case SEARCH_TERM_CREATE ->
                        "{\"termId\":1,\"version\":0,\"enabled\":true,\"dictionaryRevision\":1,\"changedFields\":[\"canonicalName\",\"aliases\"],\"name\":\"private-name\"}";
                case SEARCH_TERM_UPDATE ->
                        "{\"termId\":1,\"version\":1,\"enabled\":false,\"dictionaryRevision\":2,\"changedFields\":[\"enabled\"],\"name\":\"private-name\"}";
                case SEARCH_CORRECTION_CREATE ->
                        "{\"correctionId\":1,\"targetTermId\":2,\"version\":0,\"enabled\":true,\"dictionaryRevision\":1,\"changedFields\":[\"wrongExpression\"],\"wrongExpression\":\"private-expression\"}";
                case SEARCH_CORRECTION_UPDATE ->
                        "{\"correctionId\":1,\"targetTermId\":2,\"version\":1,\"enabled\":false,\"dictionaryRevision\":2,\"changedFields\":[\"enabled\"],\"wrongExpression\":\"private-expression\"}";
                case KNOWLEDGE_GAP_TOPIC_CREATE, KNOWLEDGE_GAP_TOPIC_UPDATE ->
                        "{\"topicId\":1,\"enabled\":true,\"version\":1,\"nameChanged\":true,\"name\":\"private-name\"}";
                case PARSE_DEAD_LETTER_QUERY, PARSE_DEAD_LETTER_REPLAY ->
                        "{\"status\":\"REPLAYED\",\"reason\":\"private-reason\"}";
                case ANSWER_CARD_CREATE, ANSWER_CARD_SAVE, ANSWER_CARD_SUBMIT, ANSWER_CARD_APPROVE,
                        ANSWER_CARD_REJECT, ANSWER_CARD_WITHDRAW, ANSWER_CARD_STEWARDSHIP_UPDATE, ANSWER_CARD_CONFIRM ->
                        "{\"cardId\":1,\"spaceId\":2,\"revisionId\":3,\"cardVersion\":1,\"state\":\"DRAFT\","
                                + "\"reasonProvided\":true,\"changedFields\":[\"answer\",\"sources\"]}";
            };
            String before = switch (scope) {
                case SEARCH_TERM_UPDATE -> "{\"termId\":1,\"version\":0,\"enabled\":true,\"dictionaryRevision\":1}";
                case SEARCH_CORRECTION_UPDATE -> "{\"correctionId\":1,\"targetTermId\":2,\"version\":0,\"enabled\":true,\"dictionaryRevision\":1}";
                default -> "{}";
            };
            var row = row(scope.name(), before, after);
            var detail = projector.detail(row);
            assertThat(detail.summaryAvailable()).as(scope.name()).isTrue();
            String json = new ObjectMapper().findAndRegisterModules().writeValueAsString(detail);
            assertThat(json).doesNotContain("private-", "beforeState", "afterState", "subject", "objectKey",
                    "password\"", "reason\"");
        }
    }

    @Test
    void changeNotesProjectOnlyFixedFieldsAcrossBothStates() throws Exception {
        var projector = new AuditSummaryProjector();
        String before = """
                {"documentId":2,"versionId":3,"baseVersionId":null,"hasNote":false,"noteVersion":0,
                 "visibleToReaders":false,"reasonProvided":false,"text":"private-before"}
                """;
        String after = """
                {"documentId":2,"versionId":3,"baseVersionId":1,"hasNote":true,"noteVersion":1,
                 "visibleToReaders":true,"reasonProvided":true,"text":"private-after",
                 "reason":"private-reason","title":"private-title","unknown":{"text":"private-nested"}}
                """;
        var detail = projector.detail(row("DOCUMENT_CHANGE_NOTE_UPDATE", before, after));
        assertThat(AuditScope.DOCUMENT_CHANGE_NOTE_UPDATE.targetType()).isEqualTo("document-version");
        assertThat(detail.summaryAvailable()).isTrue();
        assertThat(detail.changes()).containsExactly(new Change("documentId", 2L, 2L),
                new Change("versionId", 3L, 3L), new Change("baseVersionId", null, 1L),
                new Change("hasNote", false, true), new Change("noteVersion", 0L, 1L),
                new Change("visibleToReaders", false, true), new Change("reasonProvided", false, true));
        assertThat(new ObjectMapper().findAndRegisterModules().writeValueAsString(detail))
                .doesNotContain("private-", "unknown", "title", "\"text\"", "\"reason\"");
        for (String invalid : List.of("{\"baseVersionId\":\"1\"}", "{\"hasNote\":1}",
                "{\"noteVersion\":-1}", "{\"visibleToReaders\":\"true\"}", "{\"reasonProvided\":{}}")) {
            assertThat(projector.detail(row("DOCUMENT_CHANGE_NOTE_UPDATE", before, invalid))
                    .summaryAvailable()).isFalse();
        }
    }

    @Test
    void malformedUnknownAndWronglyTypedSummariesSafelyDegrade() {
        var projector = new AuditSummaryProjector();
        for (String raw : List.of("[]", "{", "null", "{} {}", "{\"enabled\":\"true\"}",
                "{\"version\":9223372036854775808}", "{\"version\":-1}", "{\"enabled\":true,\"enabled\":false}")) {
            var detail = projector.detail(row("USER_ENABLE", "{}", raw));
            assertThat(detail.summaryAvailable()).as(raw).isFalse();
            assertThat(detail.changes()).isEmpty();
        }
        assertThat(projector.detail(row("FUTURE_SCOPE", "{}", "{}")).summaryAvailable()).isFalse();
        assertThat(projector.detail(row("USER_ENABLE", "{}",
                "{\"enabled\":true,\"unknown\":{\"token\":\"private\"}}")).changes())
                .hasSize(1).allSatisfy(change -> assertThat(change.field()).isEqualTo("enabled"));
        assertThat(projector.metadata(row("AUTH_LOGIN_FAILURE", "{}", "{\"username\":\"" + "x".repeat(129) + "\"}")).attemptedUsername()).isNull();
        assertThat(projector.metadata(row("USER_CREATE", "{}", "{\"username\":\"private\"}")).attemptedUsername()).isNull();
    }

    @Test
    void spaceDeadlineAuditProjectsOnlyFixedGrantAndReviewFacts() throws Exception {
        String before = "{\"spaceId\":2,\"principalKey\":\"1:3\",\"permission\":\"view\"}";
        String after = """
                {"intent":{"private":"ignored"},"result":{"acl":{"id":8,"spaceId":2,"principalType":"USER",
                 "principalId":3,"principalKey":"1:3","principalName":"private-name","permission":"view",
                 "expiresAt":"2027-02-01T12:00:00Z","reviewDueAt":"2027-02-01T12:00:00Z",
                 "lastReviewedAt":null,"revision":2,"active":true,"reviewStatus":"UPCOMING_REVIEW"},
                 "changed":true,"replayed":false}}
                """;

        var detail = new AuditSummaryProjector().detail(row("SPACE_ACL_DEADLINE_CHANGE", before, after));

        assertThat(detail.summaryAvailable()).isTrue();
        assertThat(detail.changes()).contains(new Change("principalKey", "1:3", "1:3"),
                new Change("permission", "view", "view"),
                new Change("expiresAt", null, "2027-02-01T12:00:00Z"),
                new Change("reviewDueAt", null, "2027-02-01T12:00:00Z"),
                new Change("revision", null, 2L), new Change("active", null, true),
                new Change("reviewStatus", null, "UPCOMING_REVIEW"));
        assertThat(new ObjectMapper().findAndRegisterModules().writeValueAsString(detail))
                .doesNotContain("private-name", "intent", "result", "principalId");
    }

    @Test
    void authorizationReviewActionsProjectOnlyStableFactsAndRequireMatchingAuditOperation() throws Exception {
        var projector = new AuditSummaryProjector();
        List<ReviewAuditCase> cases = List.of(
                new ReviewAuditCase("CONFIRMED", "review-confirm", "ACTIVE", "CONFIRMED", 180,
                        "2027-02-01T12:00:00Z", "2026-12-26T12:00:00Z"),
                new ReviewAuditCase("REVOKED", "review-revoke", "REVOKED", "NOT_EVALUATED", null,
                        null, null),
                new ReviewAuditCase("REVIEW_CYCLE_CHANGED", "review-cycle-change", "ACTIVE", "PENDING", 90,
                        "2027-03-01T12:00:00Z", null));

        for (ReviewAuditCase item : cases) {
            String cycle = item.cycleDays() == null ? "null" : item.cycleDays().toString();
            String expiry = item.authorizationStatus().equals("REVOKED")
                    ? "null" : "\"2027-12-01T00:00:00Z\"";
            String due = item.reviewDueAt() == null ? "null" : "\"" + item.reviewDueAt() + "\"";
            String reviewed = item.lastReviewedAt() == null ? "null" : "\"" + item.lastReviewedAt() + "\"";
            String after = "{\"authorizationType\":\"SPACE_ACL\",\"grantId\":44,\"revision\":2,"
                    + "\"spaceId\":2,\"documentId\":null,\"userId\":null,\"roleId\":null,"
                    + "\"principalType\":\"USER\",\"principalId\":3,\"permission\":\"view\","
                    + "\"expiresAt\":" + expiry + ",\"reviewDueAt\":" + due + ",\"lastReviewedAt\":"
                    + reviewed + ",\"authorizationStatus\":\"" + item.authorizationStatus()
                    + "\",\"reviewStatus\":\"" + item.reviewStatus() + "\",\"action\":\""
                    + item.action() + "\",\"expectedRevision\":1,\"reviewCycleDays\":" + cycle
                    + ",\"title\":\"private-title\",\"reason\":\"private-reason\","
                    + "\"principalName\":\"private-name\",\"unknown\":{\"body\":\"private-body\"}}";
            var detail = projector.detail(reviewRow(item.operation(), after, 44L));

            assertThat(detail.summaryAvailable()).as(item.action()).isTrue();
            assertThat(detail.changes()).contains(new Change("action", null, item.action()),
                    new Change("authorizationStatus", null, item.authorizationStatus()),
                    new Change("reviewStatus", null, item.reviewStatus()));
            assertThat(new ObjectMapper().findAndRegisterModules().writeValueAsString(detail))
                    .doesNotContain("private-title", "private-reason", "private-name", "private-body", "unknown");
        }

        String confirmed = "{\"authorizationType\":\"SPACE_ACL\",\"grantId\":44,\"revision\":2,"
                + "\"action\":\"CONFIRMED\",\"reviewCycleDays\":180}";
        assertThat(new AuditSummaryProjector().detail(reviewRow("review-revoke", confirmed, 44L))
                .summaryAvailable()).isFalse();
        assertThat(new AuditSummaryProjector().detail(reviewRow("review-confirm",
                confirmed.replace("\"grantId\":44", "\"grantId\":45"), 44L)).summaryAvailable()).isFalse();
        assertThat(new AuditSummaryProjector().detail(reviewRow("review-confirm",
                confirmed.replace("\"reviewCycleDays\":180", "\"reviewCycleDays\":30"), 44L))
                .summaryAvailable()).isFalse();
    }

    @Test
    void historicalAuthorizationAuditsWithoutLifecycleFieldsRemainUnknown() {
        var projector = new AuditSummaryProjector();
        var oldSpaceGrant = projector.detail(row("SPACE_ACL_GRANT", "{}",
                "{\"spaceId\":2,\"principalKey\":\"1:3\",\"permission\":\"view\"}"));
        var oldDocumentGrant = projector.detail(row("DOC_ACL_GRANT", "{}",
                "{\"documentId\":2,\"principalKey\":\"3:3\",\"permission\":\"download\"}"));
        var oldRoleAssignment = projector.detail(row("USER_ROLE_ASSIGN", "{}",
                "{\"roleId\":3,\"created\":true}"));

        assertThat(oldSpaceGrant.summaryAvailable()).isTrue();
        assertThat(oldSpaceGrant.changes()).extracting(Change::field)
                .containsExactly("spaceId", "principalKey", "permission");
        assertThat(oldDocumentGrant.summaryAvailable()).isTrue();
        assertThat(oldDocumentGrant.changes()).extracting(Change::field)
                .containsExactly("documentId", "principalKey", "permission");
        assertThat(oldRoleAssignment.summaryAvailable()).isTrue();
        assertThat(oldRoleAssignment.changes()).extracting(Change::field).containsExactly("roleId", "created");
        assertThat(new ObjectMapper().findAndRegisterModules().valueToTree(oldSpaceGrant).toString())
                .doesNotContain("expiresAt", "永久", "reviewDueAt");
    }

    @Test
    void rolePermissionDirectionAndUnchangedBindingIdentifiersRemainVisible() {
        var projector = new AuditSummaryProjector();
        String grantedBefore = "{\"permission\":\"audit:read\",\"permissions\":[]}";
        String grantedAfter = "{\"permission\":\"audit:read\",\"permissions\":[\"audit:read\"]}";
        var grant = projector.detail(row("ROLE_PERMISSION_GRANT", grantedBefore, grantedAfter)).changes().getFirst();
        assertThat(grant.field()).isEqualTo("permission");
        assertThat(grant.before()).isNull();
        assertThat(grant.after()).isEqualTo("audit:read");
        var revoke = projector.detail(row("ROLE_PERMISSION_REVOKE", grantedAfter, grantedBefore)).changes().getFirst();
        assertThat(revoke.before()).isEqualTo("audit:read");
        assertThat(revoke.after()).isNull();
        var unbind = projector.detail(row("USER_ROLE_REVOKE", "{\"roleId\":7,\"bound\":true}", "{\"roleId\":7," +
                "\"bound\":false}"));
        assertThat(unbind.changes()).anySatisfy(change -> {
            assertThat(change.field()).isEqualTo("roleId");
            assertThat(change.before()).isEqualTo(7L);
            assertThat(change.after()).isEqualTo(7L);
        });
    }

    private static IdentityAuditRecord row(String scope, String before, String after) {
        if (scope.equals(AuditScope.AUTHORIZATION_REVIEW_DECISION.name())) {
            return new IdentityAuditRecord(1L, UUID.randomUUID(), scope, "request", 7L,
                    AuditScope.AUTHORIZATION_REVIEW_DECISION.targetType(), 44L,
                    "review-confirm", "SUCCESS", before, after, "private-reason", Instant.EPOCH);
        }
        if (scope.startsWith("SEARCH_TERM_") || scope.startsWith("SEARCH_CORRECTION_")) {
            return new IdentityAuditRecord(1L, UUID.randomUUID(), scope, "request", 7L,
                    scope.startsWith("SEARCH_TERM_") ? "search-term" : "search-correction", 1L,
                    "update", "SUCCESS", before, after, null, Instant.EPOCH);
        }
        return new IdentityAuditRecord(1L, UUID.randomUUID(), scope, "request", null, "user", null,
                "operation", "SUCCESS", before, after, "private-reason", Instant.EPOCH);
    }

    private static IdentityAuditRecord reviewRow(String operation, String after, long grantId) {
        return new IdentityAuditRecord(1L, UUID.randomUUID(), AuditScope.AUTHORIZATION_REVIEW_DECISION.name(),
                "request", 7L, AuditScope.AUTHORIZATION_REVIEW_DECISION.targetType(), grantId,
                operation, "SUCCESS", "{}", after, "private-reason", Instant.EPOCH);
    }

    private record ReviewAuditCase(
            String action,
            String operation,
            String authorizationStatus,
            String reviewStatus,
            Integer cycleDays,
            String reviewDueAt,
            String lastReviewedAt
    ) {
    }

    @Test
    void applicabilityProjectsBeforeAndAfterDatesAndReasonPresenceWithoutFreeText() throws Exception {
        var detail = new AuditSummaryProjector().detail(row("DOCUMENT_APPLICABILITY_UPDATE", """
                {"documentId":2,"versionId":3,"effectiveFrom":null,"untilKind":"UNDECLARED",
                 "effectiveUntil":null,"applicabilityVersion":0,"visibleToReaders":true,"reasonProvided":false}
                """, """
                {"documentId":2,"versionId":3,"effectiveFrom":"2026-01-01","untilKind":"DATE",
                 "effectiveUntil":"2026-12-31","applicabilityVersion":1,"visibleToReaders":true,"reasonProvided":true,
                 "reason":"private-reason","displayName":"private-name","title":"private-title",
                 "unknown":{"token":"private-token"}}
                """));
        assertThat(detail.summaryAvailable()).isTrue();
        assertThat(detail.changes()).contains(new Change("effectiveFrom", null, "2026-01-01"),
                new Change("effectiveUntil", null, "2026-12-31"), new Change("reasonProvided", false, true));
        assertThat(new ObjectMapper().writeValueAsString(detail.changes()))
                .doesNotContain("private-", "displayName", "title", "unknown", "token", "\"reason\"");
        assertThat(AuditScope.DOCUMENT_APPLICABILITY_UPDATE.targetType()).isEqualTo("document-version");
    }

    @Test
    void stewardshipProjectsResponsibleIdsAndDatesWithoutNames() throws Exception {
        for (AuditScope scope : List.of(AuditScope.DOCUMENT_STEWARDSHIP_UPDATE, AuditScope.DOCUMENT_STEWARDSHIP_CONFIRM)) {
            var detail = new AuditSummaryProjector().detail(row(scope.name(), """
                    {"responsibleUserId":7,"cycleMonths":12,"lastConfirmedOn":null,
                     "dueDate":"2027-03-10","stewardshipVersion":1}
                    """, """
                    {"responsibleUserId":9223372036854775807,"cycleMonths":6,"lastConfirmedOn":"2026-03-10",
                     "dueDate":"2026-09-10","stewardshipVersion":2,"displayName":"private-name",
                     "title":"private-title","reason":"private-reason","unknown":{"body":"private-body"}}
                    """));
            assertThat(scope.targetType()).isEqualTo("document");
            assertThat(detail.summaryAvailable()).isTrue();
            assertThat(detail.changes()).contains(new Change("responsibleUserId", 7L, Long.MAX_VALUE),
                    new Change("lastConfirmedOn", null, "2026-03-10"),
                    new Change("dueDate", "2027-03-10", "2026-09-10"));
            assertThat(new ObjectMapper().writeValueAsString(detail.changes()))
                    .doesNotContain("private-", "displayName", "title", "reason", "unknown");
        }
    }

    @Test
    void malformedValidityFieldsKeepMetadataButMakeSummaryUnavailable() {
        var projector = new AuditSummaryProjector();
        for (String raw : List.of("{\"effectiveFrom\":\"2026-02-30\"}", "{\"effectiveUntil\":\"1899-12-31\"}",
                "{\"effectiveUntil\":\"3000-01-01\"}", "{\"effectiveFrom\":{}}", "{\"untilKind\":\"FOREVER\"}",
                "{\"reasonProvided\":\"private-text\"}")) {
            var detail = projector.detail(row("DOCUMENT_APPLICABILITY_UPDATE", "{}", raw));
            assertThat(detail.summaryAvailable()).isFalse();
            assertThat(detail.changes()).isEmpty();
            assertThat(detail.metadata().operationScope()).isEqualTo("DOCUMENT_APPLICABILITY_UPDATE");
        }
        for (String raw : List.of("{\"cycleMonths\":1}", "{\"cycleMonths\":9}", "{\"responsibleUserId\":\"7\"}",
                "{\"lastConfirmedOn\":\"2026-3-10\"}")) {
            assertThat(projector.detail(row("DOCUMENT_STEWARDSHIP_UPDATE", "{}", raw)).summaryAvailable()).isFalse();
        }
    }

    @Test
    void loginFailureSourceStaysInStoredSummaryOnly() throws Exception {
        var projector = new AuditSummaryProjector();
        var row = row("AUTH_LOGIN_FAILURE", "{}", "{\"username\":\"alice\",\"sourceIp\":\"10.0.0.1\"}");

        assertThat(projector.metadata(row).attemptedUsername()).isEqualTo("alice");
        var detail = projector.detail(row);
        assertThat(detail.summaryAvailable()).isTrue();
        assertThat(detail.changes()).extracting(Change::field).doesNotContain("sourceIp");
        assertThat(new ObjectMapper().findAndRegisterModules().writeValueAsString(detail))
                .doesNotContain("sourceIp", "10.0.0.1");
    }

    @Test
    void batchGrantProjectsCountsWithoutPrincipalsAndKeepsSingleGrantRules() {
        var projector = new AuditSummaryProjector();
        String after = """
                {"spaceId":9223372036854775807,"grantedCount":3,"alreadyGrantedCount":1,
                 "clearanceBlockedPrincipalCount":1,"principalKey":"1:3","permission":"view",
                 "items":[{"principalType":"USER","principalId":3,"permission":"view","alreadyGranted":true}]}
                """;
        var detail = projector.detail(row("SPACE_ACL_BATCH_GRANT", "{}", after));
        assertThat(detail.summaryAvailable()).isTrue();
        assertThat(detail.changes()).containsExactly(
                new Change("spaceId", null, Long.MAX_VALUE),
                new Change("grantedCount", null, 3L),
                new Change("alreadyGrantedCount", null, 1L),
                new Change("clearanceBlockedPrincipalCount", null, 1L));
        assertThat(projector.detail(row("SPACE_ACL_GRANT", "{}", after)).changes()).containsExactly(
                new Change("spaceId", null, Long.MAX_VALUE),
                new Change("principalKey", null, "1:3"),
                new Change("permission", null, "view"));
        assertThat(AuditScope.SPACE_ACL_BATCH_GRANT.targetType()).isEqualTo("space-acl");
        assertThat(projector.detail(row("SPACE_ACL_BATCH_GRANT", "{}", "{\"grantedCount\":-1}"))
                .summaryAvailable()).isFalse();
    }

    @Test
    void batchRevokeProjectsOnlySpaceAndNonnegativeCounts() {
        var projector = new AuditSummaryProjector();
        String after = """
                {"spaceId":9223372036854775807,"removedCount":2,"absentCount":1,
                 "items":[{"principalType":"USER","principalId":3,"permission":"manage","removed":true}]}
                """;
        var detail = projector.detail(row("SPACE_ACL_BATCH_REVOKE", "{}", after));
        assertThat(detail.summaryAvailable()).isTrue();
        assertThat(detail.changes()).containsExactly(
                new Change("spaceId", null, Long.MAX_VALUE),
                new Change("removedCount", null, 2L),
                new Change("absentCount", null, 1L));
        assertThat(AuditScope.SPACE_ACL_BATCH_REVOKE.targetType()).isEqualTo("space-acl");
        for (String invalid : List.of("{\"removedCount\":-1}", "{\"absentCount\":-1}")) {
            var unavailable = projector.detail(row("SPACE_ACL_BATCH_REVOKE", "{}", invalid));
            assertThat(unavailable.summaryAvailable()).isFalse();
            assertThat(unavailable.changes()).isEmpty();
        }
        assertThat(projector.detail(row("SPACE_ACL_BATCH_GRANT", "{}", after)).changes())
                .containsExactly(new Change("spaceId", null, Long.MAX_VALUE));
    }

    @Test
    void commentPermissionIsProjectedForSpaceAndDocumentAclEvents() {
        var projector = new AuditSummaryProjector();
        for (String scope : List.of("SPACE_ACL_GRANT", "SPACE_ACL_REVOKE")) {
            var detail = projector.detail(row(scope, "{}", "{\"spaceId\":2,\"principalKey\":\"3:4\",\"permission\":\"comment\"}"));
            assertThat(detail.summaryAvailable()).as(scope).isTrue();
            assertThat(detail.changes()).as(scope).contains(new Change("permission", null, "comment"));
        }
        for (String scope : List.of("DOC_ACL_GRANT", "DOC_ACL_REVOKE")) {
            var detail = projector.detail(row(scope, "{}", "{\"documentId\":2,\"principalKey\":\"1:3\",\"permission\":\"comment\"}"));
            assertThat(detail.summaryAvailable()).as(scope).isTrue();
            assertThat(detail.changes()).as(scope).contains(new Change("permission", null, "comment"));
        }
        assertThat(projector.detail(row("SPACE_ACL_GRANT", "{}", "{\"spaceId\":2,\"principalKey\":\"1:3\",\"permission\":\"share\"}"))
                .summaryAvailable()).isFalse();
    }

    @Test
    void metadataCollectionsAreBoundedExactAndDoNotExposeContent() throws Exception {
        var projector = new AuditSummaryProjector();
        var detail = projector.detail(row("DOCUMENT_METADATA_UPDATE",
                "{\"tagIds\":[9223372036854775807],\"categoryId\":null,\"metadataVersion\":0}",
                "{\"tagIds\":[],\"categoryId\":null,\"metadataVersion\":1,\"changedFields\":[\"title\",\"tagIds\"],\"summary\":\"private-content\"}"));
        assertThat(detail.summaryAvailable()).isTrue();
        assertThat(detail.changes()).anySatisfy(change -> {
            assertThat(change.field()).isEqualTo("tagIds");
            assertThat(change.before()).isEqualTo(List.of(Long.MAX_VALUE));
            assertThat(change.after()).isEqualTo(List.of());
        });
        assertThat(new ObjectMapper().findAndRegisterModules().writeValueAsString(detail)).doesNotContain("private-content");
        for (String bad : List.of("{\"tagIds\":[1,1]}", "{\"tagIds\":[null]}", "{\"tagIds\":[{}]}",
                "{\"tagIds\":[\"name\"]}", "{\"changedFields\":[\"spaceId\"]}", "{\"changedFields\":[\"title\",\"title\"]}")) {
            assertThat(projector.detail(row("DOCUMENT_METADATA_UPDATE", "{}", bad)).summaryAvailable()).isFalse();
        }
    }

    @Test
    void historicalMissingCategoryDoesNotBecomeExplicitUncategorized() {
        var projector = new AuditSummaryProjector();
        assertThat(projector.detail(row("DOCUMENT_RELOCATE", "{\"spaceId\":1}", "{\"spaceId\":2}")).changes())
                .noneMatch(change -> change.field().equals("categoryId") || change.field().equals("metadataVersion"));
        assertThat(projector.detail(row("DOCUMENT_RELOCATE", "{\"categoryId\":null}", "{\"categoryId\":null}")).changes())
                .anySatisfy(change -> {
                    assertThat(change.field()).isEqualTo("categoryId");
                    assertThat(change.before()).isNull();
                    assertThat(change.after()).isNull();
                });
    }

    @Test
    void invalidSsoEnumsDegradeAndNeverAddLoginUsername() {
        var projector = new AuditSummaryProjector();
        assertThat(projector.detail(row("SSO_LOGIN", "{}", "{\"platform\":\"attacker\",\"resultCode\":\"OK\"}")).summaryAvailable()).isFalse();
        assertThat(projector.detail(row("SSO_BIND", "{}", "{\"platform\":\"wecom\",\"resultCode\":\"private\"}")).summaryAvailable()).isFalse();
        assertThat(projector.metadata(row("SSO_LOGIN", "{}", "{\"username\":\"private\"}")).attemptedUsername()).isNull();
    }

    /**
     * 管理端删除的生产形状：{@code before_state} 含定位字段与可能被夹带的敏感值，
     * {@code after_state} 为空对象。投影只能露出所属空间与归档状态。
     */
    @Test
    void adminDeleteProjectsOnlyLocatingFieldsAndLeavesOtherScopesUnchanged() throws Exception {
        var projector = new AuditSummaryProjector();
        String before = "{\"documentId\":10,\"spaceId\":2,\"spaceArchived\":true,\"title\":\"private-title\"," +
                "\"fileName\":\"private-file\",\"objectKey\":\"documents/private-key\"}";
        var detail = projector.detail(row("DOCUMENT_ADMIN_DELETE", before, "{}"));
        assertThat(detail.summaryAvailable()).isTrue();
        assertThat(detail.changes()).extracting(Change::field).containsExactly("spaceId", "spaceArchived");
        assertThat(detail.changes()).anySatisfy(change -> {
            assertThat(change.field()).isEqualTo("spaceId");
            assertThat(change.before()).isEqualTo(2L);
            assertThat(change.after()).isNull();
        });
        assertThat(detail.changes()).anySatisfy(change -> {
            assertThat(change.field()).isEqualTo("spaceArchived");
            assertThat(change.before()).isEqualTo(true);
            assertThat(change.after()).isNull();
        });
        String json = new ObjectMapper().findAndRegisterModules().writeValueAsString(detail);
        assertThat(json).doesNotContain("private-", "documents/", "title", "fileName", "objectKey");
        assertThat(projector.detail(row("DOCUMENT_ADMIN_DELETE", "{\"spaceId\":0}", "{}")).summaryAvailable()).isFalse();
        assertThat(projector.detail(row("DOCUMENT_ADMIN_DELETE", "{\"spaceArchived\":\"true\"}", "{}")).summaryAvailable()).isFalse();
        // 同一载荷喂给既有操作域：spaceArchived 不会被别的规则捡走，DOC_ACL 仍只投影自己的字段。
        assertThat(projector.detail(row("DOC_ACL_REVOKE", before, "{}")).changes())
                .extracting(Change::field).containsExactly("documentId");
        assertThat(projector.detail(row("DOCUMENT_RELOCATE", before, "{}")).changes())
                .extracting(Change::field).containsExactly("spaceId");
    }
}
