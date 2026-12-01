package com.zhishiku.kb.app.controller.conflict;

import cn.dev33.satoken.stp.StpUtil;
import com.zhishiku.kb.app.domain.req.conflict.ConflictRequests;
import com.zhishiku.kb.app.domain.vo.conflict.ConflictViews;
import com.zhishiku.kb.app.enums.conflict.ConflictCheckState;
import com.zhishiku.kb.app.service.impl.conflict.ConflictAccessFailure;
import com.zhishiku.kb.app.service.impl.conflict.ConflictCancelService;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;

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

class ConflictLifecycleControllerTest {
    @Test
    void minimalReceiptPreservesExactIdAndCannotBeCached() {
        var service = mock(ConflictCancelService.class);
        var controller = new ConflictLifecycleController(service, mock(com.zhishiku.kb.app.service.impl.conflict.ConflictContentService.class));
        var id = UUID.randomUUID();
        var receipt = new ConflictViews.ExecutionReceipt(id, "9007199254740993", ConflictCheckState.CANCELLED,
                OffsetDateTime.now());
        when(service.cancel(any(), anyLong(), any())).thenReturn(receipt);
        try (var login = mockStatic(StpUtil.class)) {
            login.when(StpUtil::getTokenValue).thenReturn("token");
            var response = controller.cancel(receipt.checkId(), request("{\"requestId\":\"" + id + "\"}"));
            assertThat(response.getHeaders().getCacheControl()).isEqualTo("no-store");
            assertThat(response.getBody().data()).isEqualTo(receipt);
            verify(service).cancel("token", 9007199254740993L, new ConflictRequests.Command(id));
        }
    }

    @Test
    void rejectsNumericAmbiguityDuplicateFieldsAndOversizedCommands() {
        for (var id : List.of("01", "-1", "0", "9223372036854775808", "1e2")) {
            assertThatThrownBy(() -> ConflictInput.id(id)).isInstanceOf(ConflictAccessFailure.class);
        }
        for (var body : List.of("{\"requestId\":null}", "{\"requestId\":1,\"requestId\":2}", "{}", "x".repeat(1025))) {
            assertThatThrownBy(() -> ConflictInput.command(request(body))).isInstanceOf(ConflictAccessFailure.class);
        }
    }

    private static MockHttpServletRequest request(String body) {
        var request = new MockHttpServletRequest();
        request.setContent(body.getBytes(StandardCharsets.UTF_8));
        return request;
    }
}
