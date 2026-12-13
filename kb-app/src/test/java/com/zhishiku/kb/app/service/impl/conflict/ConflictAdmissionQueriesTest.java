package com.zhishiku.kb.app.service.impl.conflict;

import com.zhishiku.kb.app.auth.service.PermissionService;
import com.zhishiku.kb.app.config.KnowledgeConflictProperties;
import com.zhishiku.kb.app.domain.dto.conflict.ConflictCandidateRow;
import com.zhishiku.kb.app.domain.req.conflict.ConflictRequests;
import com.zhishiku.kb.app.domain.vo.conflict.ConflictViews;
import com.zhishiku.kb.app.enums.conflict.ConflictCommandState;
import com.zhishiku.kb.app.enums.conflict.ConflictCommandType;
import com.zhishiku.kb.app.enums.conflict.ConflictErrorCode;
import com.zhishiku.kb.app.mapper.conflict.KnowledgeConflictMapper;
import com.zhishiku.kb.app.query.QueryCursor;
import com.zhishiku.kb.app.query.QueryException;
import com.zhishiku.kb.common.enums.conflict.ConflictApplicabilityKind;
import com.zhishiku.kb.common.enums.conflict.ConflictSourceRole;
import com.zhishiku.kb.common.security.PermissionScope;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyShort;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ConflictAdmissionQueriesTest {
    private final ConflictAccess access = mock(ConflictAccess.class);
    private final PermissionService permissions = mock(PermissionService.class);
    private final KnowledgeConflictMapper mapper = mock(KnowledgeConflictMapper.class);
    private final KnowledgeConflictProperties properties = properties();
    private final PermissionService.PrincipalHandle principal = mock(PermissionService.PrincipalHandle.class);
    private final ConflictAdmissionQueries queries = new ConflictAdmissionQueries(access, mapper, permissions,
            properties);
    private final ConflictAccess.CurrentIdentity identity = new ConflictAccess.CurrentIdentity(41, 9);

    @BeforeEach
    void setUp() {
        when(access.currentIdentity("session")).thenReturn(identity);
        when(permissions.principalOf(41)).thenReturn(principal);
        when(permissions.resolve(principal, PermissionService.PERM_VIEW)).thenReturn(
                PermissionScope.of(41, (short) 2, List.of(7L), List.of("1:41", "2:8")));
    }

    @Test
    void candidatesAreFilteredBeforePagingAndBindTheCursorToRoleAndKeyword() {
        var rows = List.of(candidate(10), candidate(9), candidate(8));
        when(mapper.candidates(anyList(), anyShort(), eq(true), eq("%差旅\\%%"), eq(null), eq(3)))
                .thenReturn(rows);
        var query = new ConflictRequests.CandidateQuery(ConflictSourceRole.MAIN, "差旅%", null, 2);

        ConflictViews.CandidatePage page = queries.candidates("session", query);

        assertThat(page.items()).extracting(ConflictViews.Candidate::documentId).containsExactly("10", "9");
        assertThat(page.hasMore()).isTrue();
        QueryCursor cursor = QueryCursor.decode(page.nextCursor(), "conflict-candidates");
        cursor.verify("conflict-candidates", filters(ConflictSourceRole.MAIN, "差旅%", 2));
        assertThat(cursor.id()).isEqualTo(9);
        verify(mapper).candidates(anyList(), anyShort(), eq(true), eq("%差旅\\%%"), eq(null), eq(3));
    }

    @Test
    void referenceCandidatesDoNotRequireEditAndEmptyPermissionsReturnAnEmptyPage() {
        when(mapper.candidates(anyList(), anyShort(), eq(false), eq(null), eq(null), eq(21)))
                .thenReturn(List.of(candidate(9)));
        var query = new ConflictRequests.CandidateQuery(ConflictSourceRole.REFERENCE, null, null, 20);

        assertThat(queries.candidates("session", query).items()).hasSize(1);
        verify(mapper).candidates(anyList(), anyShort(), eq(false), eq(null), eq(null), eq(21));

        when(permissions.resolve(principal, PermissionService.PERM_VIEW)).thenReturn(PermissionScope.denyAll(41));
        var empty = queries.candidates("session", query);
        assertThat(empty.items()).isEmpty();
        assertThat(empty.hasMore()).isFalse();
        verify(mapper, org.mockito.Mockito.times(1)).candidates(anyList(), anyShort(), eq(false), eq(null), eq(null), eq(21));
    }

    @Test
    void fixedCandidateRechecksExactVersionAndRoleSpecificAuthorizationWithoutVersionFallback() {
        when(mapper.candidateByIdentity(anyList(), anyShort(), eq(true), eq(9007199254740993L), eq(21L)))
                .thenReturn(new ConflictCandidateRow(9007199254740993L, "当前资料", "空间", 21, 3, 4,
                        ConflictApplicabilityKind.DATE, LocalDate.of(2026, 1, 1), LocalDate.of(2027, 1, 1)));

        var main = queries.fixedCandidate("session", ConflictSourceRole.MAIN, 9007199254740993L, 21);

        assertThat(main.documentId()).isEqualTo("9007199254740993");
        assertThat(main.applicabilityRevision()).isEqualTo("4");
        verify(mapper).candidateByIdentity(anyList(), anyShort(), eq(true), eq(9007199254740993L), eq(21L));

        when(mapper.candidateByIdentity(anyList(), anyShort(), eq(false), eq(12L), eq(22L)))
                .thenReturn(new ConflictCandidateRow(12, "参考资料", "空间", 22, 3, 4,
                        ConflictApplicabilityKind.DATE, LocalDate.of(2026, 1, 1), LocalDate.of(2027, 1, 1)));
        assertThat(queries.fixedCandidate("session", ConflictSourceRole.REFERENCE, 12, 22).documentId())
                .isEqualTo("12");
        verify(mapper).candidateByIdentity(anyList(), anyShort(), eq(false), eq(12L), eq(22L));

        assertThatThrownBy(() -> queries.fixedCandidate("session", ConflictSourceRole.MAIN, 12, 23))
                .isInstanceOfSatisfying(ConflictAccessFailure.class, failure -> {
                    assertThat(failure.httpStatus()).isEqualTo(404);
                    assertThat(failure.errorCode()).isEqualTo(ConflictErrorCode.FORBIDDEN_OR_NOT_FOUND);
                });
    }

    @Test
    void cursorFromDifferentRoleOrKeywordIsRejectedBeforeCandidateQuery() {
        String cursor = QueryCursor.encode("conflict-candidates",
                filters(ConflictSourceRole.MAIN, "原关键字", 20), 9);
        var query = new ConflictRequests.CandidateQuery(ConflictSourceRole.REFERENCE, "新关键字", cursor, 20);

        assertThatThrownBy(() -> queries.candidates("session", query)).isInstanceOf(QueryException.class);

        verify(mapper, never()).candidates(anyList(), anyShort(), anyBoolean(), anyString(), isNull(), anyInt());
    }

    @Test
    void commandLookupReturnsOnlyTheLiveOwnersMinimalReceipt() {
        UUID requestId = UUID.fromString("50000000-0000-4000-8000-000000000001");
        var row = new com.zhishiku.kb.app.domain.conflict.ConflictCommandReceiptEntity();
        row.setCommandType(ConflictCommandType.CREATE);
        row.setState(ConflictCommandState.ACCEPTED);
        row.setCreatedAt(OffsetDateTime.parse("2026-11-30T12:00:00Z"));
        when(mapper.liveCommandReceipt(any(), eq(41L))).thenReturn(row);

        var receipt = queries.command("session", requestId);

        assertThat(receipt.requestId()).isEqualTo(requestId);
        assertThat(receipt.operation()).isEqualTo(ConflictCommandType.CREATE);
        assertThat(receipt.state()).isEqualTo(ConflictCommandState.ACCEPTED);
        assertThat(receipt.completedAt()).isNull();
        verify(mapper).liveCommandReceipt(ConflictCommandDigest.request(requestId), 41);
    }

    @Test
    void missingCommandReceiptIsHiddenAndFeatureOffRejectsCandidateQueries() {
        UUID requestId = UUID.randomUUID();
        assertThatThrownBy(() -> queries.command("session", requestId))
                .isInstanceOfSatisfying(ConflictAccessFailure.class, failure -> {
                    assertThat(failure.httpStatus()).isEqualTo(404);
                    assertThat(failure.errorCode()).isEqualTo(ConflictErrorCode.REQUEST_NOT_FOUND);
                });

        properties.setEnabled(false);
        assertThatThrownBy(() -> queries.candidates("session",
                new ConflictRequests.CandidateQuery(ConflictSourceRole.MAIN, null, null, 20)))
                .isInstanceOfSatisfying(ConflictAccessFailure.class, failure ->
                        assertThat(failure.errorCode()).isEqualTo(ConflictErrorCode.FEATURE_DISABLED));
    }

    private static ConflictCandidateRow candidate(long id) {
        return new ConflictCandidateRow(id, "差旅办法", "财务空间", id + 1000, 3, 4,
                ConflictApplicabilityKind.DATE, LocalDate.of(2026, 1, 1), LocalDate.of(2027, 1, 1));
    }

    private static Map<String, Object> filters(ConflictSourceRole role, String keyword, int limit) {
        return com.zhishiku.kb.app.query.QueryParameters.filters("actor", 41, "epoch", 9,
                "role", role, "keyword", keyword, "limit", limit);
    }

    private static KnowledgeConflictProperties properties() {
        var value = new KnowledgeConflictProperties();
        value.setEnabled(true);
        value.setSecret("0123456789abcdef0123456789abcdef");
        return value;
    }
}
