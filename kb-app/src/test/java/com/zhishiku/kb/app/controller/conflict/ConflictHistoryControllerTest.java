package com.zhishiku.kb.app.controller.conflict;

import cn.dev33.satoken.stp.StpUtil;
import com.zhishiku.kb.app.domain.req.conflict.ConflictRequests;
import com.zhishiku.kb.app.domain.vo.conflict.ConflictViews;
import com.zhishiku.kb.app.service.impl.conflict.ConflictAccessFailure;
import com.zhishiku.kb.app.service.impl.conflict.ConflictHistoryService;
import com.zhishiku.kb.app.service.impl.conflict.ConflictReviewService;
import com.zhishiku.kb.common.enums.conflict.ConflictReviewDecision;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.util.LinkedMultiValueMap;

import java.nio.charset.StandardCharsets;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ConflictHistoryControllerTest {
    @Test
    void listDetailReviewWriteAndHistoryAreNoStoreAndKeepExactIds() {
        var history = mock(ConflictHistoryService.class);
        var reviews = mock(ConflictReviewService.class);
        var controller = new ConflictHistoryController(history);
        var reviewController = new ConflictReviewController(reviews);
        when(history.list(any(), any())).thenReturn(new ConflictViews.CheckPage(List.of(), false, null));
        when(history.detail(any(), anyLong())).thenReturn(new ConflictViews.CheckDetail(null, List.of()));
        var revision = new ConflictViews.ReviewDetail("1", ConflictReviewDecision.NEEDS_REVIEW, "需核实😀", OffsetDateTime.now());
        when(reviews.save(any(), anyLong(), anyLong(), any())).thenReturn(revision);
        when(reviews.history(any(), anyLong(), anyLong())).thenReturn(List.of(revision));
        try (var login = mockStatic(StpUtil.class)) {
            login.when(StpUtil::getTokenValue).thenReturn("token");
            assertThat(controller.list(new LinkedMultiValueMap<>()).getHeaders().getCacheControl()).isEqualTo("no-store");
            assertThat(controller.detail("9007199254740993").getHeaders().getCacheControl()).isEqualTo("no-store");
            var id = UUID.randomUUID();
            var request = request("{\"requestId\":\"" + id + "\",\"expectedRevision\":\"0\",\"decision\":\"NEEDS_REVIEW\",\"reason\":\"需核实😀\"}");
            assertThat(reviewController.save("9007199254740993", "81", request).getHeaders().getCacheControl()).isEqualTo("no-store");
            assertThat(reviewController.history("9007199254740993", "81").getBody().data()).containsExactly(revision);
            verify(reviews).save("token", 9007199254740993L, 81, new ConflictRequests.Review(id, "0", ConflictReviewDecision.NEEDS_REVIEW, "需核实😀"));
        }
    }

    @Test
    void reviewDecoderRejectsRepeatedUnknownAndOversizedDataWithoutReturningText() {
        for (String body : List.of("{\"reason\":\"私密\",\"reason\":\"重复\"}", "{\"extra\":\"私密\"}", "私".repeat(6000))) {
            assertThatThrownBy(() -> ConflictInput.review(request(body))).isInstanceOfSatisfying(ConflictAccessFailure.class,
                    error -> assertThat(error.getMessage()).doesNotContain("私密", body));
        }
    }

    private static MockHttpServletRequest request(String body) {
        var request = new MockHttpServletRequest();
        request.setContent(body.getBytes(StandardCharsets.UTF_8));
        return request;
    }
}
