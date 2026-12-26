package com.zhishiku.kb.app.auth.web;

import com.zhishiku.kb.app.auth.model.AuthorizationReviewItem;
import com.zhishiku.kb.app.auth.model.AuthorizationReviewCommandRequest;
import com.zhishiku.kb.app.auth.model.AuthorizationReviewCommandResult;
import com.zhishiku.kb.app.auth.service.AuthorizationReviewCommandService;
import com.zhishiku.kb.app.auth.service.AuthorizationReviewQueryService;
import com.zhishiku.kb.app.config.GlobalExceptionHandler;
import com.zhishiku.kb.app.query.QueryPage;
import com.zhishiku.kb.app.query.web.AdminQueryAdvice;
import com.zhishiku.kb.common.security.IdentityException;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class AuthorizationReviewControllerTest {
    @Test
    void listUsesNoStoreAndReturnsConcreteAuthorizationItemPage() throws Exception {
        var service = mock(AuthorizationReviewQueryService.class);
        var commands = mock(AuthorizationReviewCommandService.class);
        OffsetDateTime reviewDue = OffsetDateTime.parse("2027-01-01T00:00:00Z");
        var item = new AuthorizationReviewItem("SPACE_ACL", 31L, 4L, 3L, null, null, null,
                "USER", 7L, "view", null, reviewDue, null, "ACTIVE", "REVIEW_DUE");
        when(service.list(any())).thenReturn(new QueryPage<>(List.of(item), false, null));
        var mvc = MockMvcBuilders.standaloneSetup(new AuthorizationReviewController(service, commands))
                .setControllerAdvice(new GlobalExceptionHandler(), new AdminQueryAdvice()).build();

        mvc.perform(get("/api/admin/authorization-reviews").param("type", "SPACE_ACL")
                        .param("status", "REVIEW_DUE").param("limit", "10"))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.data.items[0].authorizationType").value("SPACE_ACL"))
                .andExpect(jsonPath("$.data.items[0].grantId").value(31))
                .andExpect(jsonPath("$.data.items[0].authorizationStatus").value("ACTIVE"))
                .andExpect(jsonPath("$.data.items[0].reviewStatus").value("REVIEW_DUE"))
                .andExpect(jsonPath("$.data.total").doesNotExist());

        verify(service).list(Map.of("type", List.of("SPACE_ACL"), "status", List.of("REVIEW_DUE"),
                "limit", List.of("10")));
    }

    @Test
    void commandsBindRevisionAndRequestIdAndReturnNoStoreReceipt() throws Exception {
        var service = mock(AuthorizationReviewQueryService.class);
        var commands = mock(AuthorizationReviewCommandService.class);
        var result = new AuthorizationReviewCommandResult("SPACE_ACL", 31L, "CONFIRMED", 4L, 180,
                5L, 3L, null, null, null, "USER", 7L, "view", null,
                OffsetDateTime.parse("2027-06-01T00:00:00Z"),
                OffsetDateTime.parse("2026-12-26T12:00:00Z"), "ACTIVE", "CONFIRMED", false);
        when(commands.confirm(eq("SPACE_ACL"), eq(31L), any(AuthorizationReviewCommandRequest.class),
                eq("review-request"))).thenReturn(result);
        when(commands.changeReviewCycle(eq("SPACE_ACL"), eq(31L), any(AuthorizationReviewCommandRequest.class),
                eq("cycle-request"))).thenReturn(result);
        when(commands.revoke(eq("SPACE_ACL"), eq(31L), any(AuthorizationReviewCommandRequest.class),
                eq("revoke-request"))).thenReturn(result);
        var mvc = MockMvcBuilders.standaloneSetup(new AuthorizationReviewController(service, commands))
                .setControllerAdvice(new GlobalExceptionHandler(), new AdminQueryAdvice()).build();

        mvc.perform(post("/api/admin/authorization-reviews/SPACE_ACL/31/confirm")
                        .header("X-Request-Id", "review-request")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"expectedRevision\":4,\"reviewCycleDays\":180}"))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.data.action").value("CONFIRMED"))
                .andExpect(jsonPath("$.data.expiresAt").doesNotExist());

        mvc.perform(post("/api/admin/authorization-reviews/SPACE_ACL/31/review-cycle")
                        .header("X-Request-Id", "cycle-request")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"expectedRevision\":4,\"reviewCycleDays\":180}"))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "no-store"));

        mvc.perform(post("/api/admin/authorization-reviews/SPACE_ACL/31/revoke")
                        .header("X-Request-Id", "revoke-request")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"expectedRevision\":4}"))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "no-store"));

        verify(commands).confirm(eq("SPACE_ACL"), eq(31L),
                eq(new AuthorizationReviewCommandRequest(4L, 180)), eq("review-request"));
        verify(commands).changeReviewCycle(eq("SPACE_ACL"), eq(31L),
                eq(new AuthorizationReviewCommandRequest(4L, 180)), eq("cycle-request"));
        verify(commands).revoke(eq("SPACE_ACL"), eq(31L),
                eq(new AuthorizationReviewCommandRequest(4L, null)), eq("revoke-request"));
    }

    @Test
    void commandFailuresUseFixedNoStoreErrorProjection() throws Exception {
        var service = mock(AuthorizationReviewQueryService.class);
        var commands = mock(AuthorizationReviewCommandService.class);
        when(commands.confirm(eq("SPACE_ACL"), eq(31L), any(AuthorizationReviewCommandRequest.class),
                eq("denied-request"))).thenThrow(IdentityException.forbidden("private-target-detail"));
        var mvc = MockMvcBuilders.standaloneSetup(new AuthorizationReviewController(service, commands))
                .setControllerAdvice(new GlobalExceptionHandler(), new AdminQueryAdvice()).build();

        mvc.perform(post("/api/admin/authorization-reviews/SPACE_ACL/31/confirm")
                        .header("X-Request-Id", "denied-request")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"expectedRevision\":4,\"reviewCycleDays\":180}"))
                .andExpect(status().isForbidden())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.message").value("查询访问被拒绝"))
                .andExpect(jsonPath("$.message").value(org.hamcrest.Matchers.not(org.hamcrest.Matchers.containsString(
                        "private-target-detail"))));
    }
}
