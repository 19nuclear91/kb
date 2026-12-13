package com.zhishiku.kb.app.controller.conflict;

import cn.dev33.satoken.stp.StpUtil;
import com.zhishiku.kb.app.domain.req.conflict.ConflictRequests;
import com.zhishiku.kb.app.domain.vo.conflict.ConflictViews;
import com.zhishiku.kb.app.enums.conflict.ConflictCheckState;
import com.zhishiku.kb.app.enums.conflict.ConflictCommandState;
import com.zhishiku.kb.app.enums.conflict.ConflictCommandType;
import com.zhishiku.kb.app.enums.conflict.ConflictErrorCode;
import com.zhishiku.kb.app.service.impl.conflict.ConflictAccessFailure;
import com.zhishiku.kb.app.service.impl.conflict.ConflictAdmissionQueries;
import com.zhishiku.kb.app.service.impl.conflict.ConflictCreateService;
import com.zhishiku.kb.common.api.R;
import com.zhishiku.kb.common.enums.conflict.ConflictApplicabilityKind;
import com.zhishiku.kb.common.enums.conflict.ConflictSourceRole;
import org.junit.jupiter.api.Test;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.util.LinkedMultiValueMap;

import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ConflictAdmissionControllerTest {
    private final ConflictCreateService create = mock(ConflictCreateService.class);
    private final ConflictAdmissionQueries queries = mock(ConflictAdmissionQueries.class);
    private final ConflictAdmissionController controller = new ConflictAdmissionController(create, queries);

    @Test
    void createPassesStrictlyDecodedPayloadAndReturnsNoStoreTypedReceipt() throws Exception {
        UUID requestId = UUID.fromString("40000000-0000-4000-8000-000000000001");
        var accepted = new ConflictViews.Accepted("1234567890123", ConflictCheckState.PENDING,
                OffsetDateTime.parse("2026-11-30T12:00:00+08:00"));
        when(create.create(any(), any())).thenReturn(accepted);
        var request = jsonRequest("""
                {"requestId":"40000000-0000-4000-8000-000000000001",
                 "main":{"documentId":"1001","versionId":"9007199254740993","applicabilityRevision":"0"},
                 "references":[{"documentId":"1002","versionId":"2002","applicabilityRevision":"4"}]}
                """);

        try (var session = mockStatic(StpUtil.class)) {
            session.when(StpUtil::getTokenValue).thenReturn("session-token");
            ResponseEntity<R<ConflictViews.Accepted>> response = controller.create(request);

            assertThat(response.getHeaders().getCacheControl()).isEqualTo("no-store");
            assertThat(response.getBody().data()).isEqualTo(accepted);
            var captor = org.mockito.ArgumentCaptor.forClass(ConflictRequests.Create.class);
            verify(create).create(org.mockito.ArgumentMatchers.eq("session-token"), captor.capture());
            assertThat(captor.getValue().requestId()).isEqualTo(requestId);
            assertThat(captor.getValue().main().versionId()).isEqualTo("9007199254740993");
        }
    }

    @Test
    void candidatesAndCommandRecoveryReturnNoStoreAndPreserveExactLongIdentifiers() {
        var filters = new LinkedMultiValueMap<String, String>();
        filters.add("role", "REFERENCE");
        filters.add("keyword", "差旅");
        filters.add("limit", "20");
        var candidate = new ConflictViews.Candidate("9007199254740993", "差旅办法", "财务空间",
                "9007199254740995", 3, "4", ConflictApplicabilityKind.DATE,
                LocalDate.of(2026, 1, 1), LocalDate.of(2027, 1, 1));
        when(queries.candidates(any(), any())).thenReturn(new ConflictViews.CandidatePage(List.of(candidate), false, null));
        UUID requestId = UUID.fromString("40000000-0000-4000-8000-000000000002");
        when(queries.command(any(), any())).thenReturn(new ConflictViews.CommandReceipt(requestId,
                ConflictCommandType.CREATE, ConflictCommandState.ACCEPTED, null,
                OffsetDateTime.parse("2026-11-30T12:00:00Z")));

        try (var session = mockStatic(StpUtil.class)) {
            session.when(StpUtil::getTokenValue).thenReturn("session-token");
            var candidatesResponse = controller.candidates(filters);
            var commandResponse = controller.command(requestId.toString());

            assertThat(candidatesResponse.getHeaders().getCacheControl()).isEqualTo("no-store");
            assertThat(candidatesResponse.getBody().data().items().getFirst().documentId()).isEqualTo("9007199254740993");
            assertThat(commandResponse.getHeaders().getCacheControl()).isEqualTo("no-store");
            assertThat(commandResponse.getBody().data().requestId()).isEqualTo(requestId);
            verify(queries).candidates("session-token", new ConflictRequests.CandidateQuery(
                    ConflictSourceRole.REFERENCE, "差旅", null, 20));
        }
    }

    @Test
    void fixedCandidatePathBindsExactLongIdsAndRoleAndReturnsNoStore() {
        var candidate = new ConflictViews.Candidate("9007199254740993", "当前资料", "空间", "9007199254740995",
                3, "8", ConflictApplicabilityKind.DATE, LocalDate.of(2026, 1, 1), LocalDate.of(2027, 1, 1));
        when(queries.fixedCandidate(any(), any(), any(Long.class), any(Long.class))).thenReturn(candidate);
        var parameters = new LinkedMultiValueMap<String, String>();
        parameters.add("role", "MAIN");

        try (var session = mockStatic(StpUtil.class)) {
            session.when(StpUtil::getTokenValue).thenReturn("session-token");
            var response = controller.fixedCandidate("9007199254740993", "9007199254740995", parameters);

            assertThat(response.getHeaders().getCacheControl()).isEqualTo("no-store");
            assertThat(response.getBody().data().applicabilityRevision()).isEqualTo("8");
            verify(queries).fixedCandidate("session-token", ConflictSourceRole.MAIN, 9007199254740993L,
                    9007199254740995L);
        }
    }

    @Test
    void strictDecoderRejectsDuplicateUnknownAndMalformedFieldsAndOversizedBody() {
        assertInvalid("""
                {"requestId":"40000000-0000-4000-8000-000000000001",
                 "requestId":"40000000-0000-4000-8000-000000000002",
                 "main":{"documentId":"1","versionId":"2","applicabilityRevision":"0"},
                 "references":[{"documentId":"3","versionId":"4","applicabilityRevision":"0"}]}
                """);
        assertInvalid("""
                {"requestId":"40000000-0000-4000-8000-000000000001","extra":1,
                 "main":{"documentId":"1","versionId":"2","applicabilityRevision":"0"},
                 "references":[{"documentId":"3","versionId":"4","applicabilityRevision":"0"}]}
                """);
        assertThatThrownBy(() -> ConflictInput.create(jsonRequest("{".repeat(4097))))
                .isInstanceOfSatisfying(ConflictAccessFailure.class, failure -> {
                    assertThat(failure.httpStatus()).isEqualTo(413);
                    assertThat(failure.errorCode()).isEqualTo(ConflictErrorCode.VALIDATION_FAILED);
                });
    }

    @Test
    void duplicateCandidateQueryParametersAreRejected() {
        var parameters = new LinkedMultiValueMap<String, String>();
        parameters.add("role", "MAIN");
        parameters.add("role", "REFERENCE");
        assertThatThrownBy(() -> ConflictInput.candidates(parameters)).hasMessage("查询参数无效");
        assertThatThrownBy(() -> ConflictInput.fixedCandidateRole(new LinkedMultiValueMap<>(
                java.util.Map.of("role", List.of("MAIN"), "unexpected", List.of("1")))))
                .hasMessage("查询参数无效");
    }

    @Test
    void errorAdviceUsesNoStoreFixedCodeAndSafeMessage() {
        var response = new ConflictAdmissionAdvice().failure(
                new ConflictAccessFailure(ConflictErrorCode.SOURCE_CHANGED, 409));

        assertThat(response.getHeaders().getCacheControl()).isEqualTo("no-store");
        assertThat(response.getStatusCode().value()).isEqualTo(409);
        assertThat(response.getBody().data().errorCode()).isEqualTo(ConflictErrorCode.SOURCE_CHANGED);
        assertThat(response.getBody().message()).doesNotContain("正文", "1001", "private");
    }

    private static void assertInvalid(String body) {
        assertThatThrownBy(() -> ConflictInput.create(jsonRequest(body)))
                .isInstanceOfSatisfying(ConflictAccessFailure.class, failure -> {
                    assertThat(failure.httpStatus()).isEqualTo(400);
                    assertThat(failure.errorCode()).isEqualTo(ConflictErrorCode.VALIDATION_FAILED);
                });
    }

    private static MockHttpServletRequest jsonRequest(String body) {
        var request = new MockHttpServletRequest();
        request.setContentType("application/json");
        request.setContent(body.getBytes(StandardCharsets.UTF_8));
        return request;
    }
}
