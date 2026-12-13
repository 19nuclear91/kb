package com.zhishiku.kb.app.controller.health;

import cn.dev33.satoken.stp.StpUtil;
import com.zhishiku.kb.app.domain.vo.health.HealthScanStatusVo;
import com.zhishiku.kb.app.service.health.HealthFailure;
import com.zhishiku.kb.app.service.impl.health.HealthScanCommandService;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.time.OffsetDateTime;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class HealthScanControllerTest {
    private static final String REQUEST_ID = "ef25260a-d692-4ac7-9d1a-44b239eaccf1";
    private static final String SCAN_ID = "73c03dd7-a6c6-4b85-953c-9ddb48a9b34b";
    private static final String TOKEN = "session-token";

    @Test
    void explicitCreateAndRequestReplayUse201Then200AndAlwaysNoStore() throws Exception {
        var service = mock(HealthScanCommandService.class);
        var acceptedAt = OffsetDateTime.parse("2026-12-12T12:00:00+08:00");
        when(service.create(9, TOKEN, REQUEST_ID)).thenReturn(
                new HealthScanStatusVo(SCAN_ID, "9", "QUEUED", acceptedAt, false),
                new HealthScanStatusVo(SCAN_ID, "9", "RUNNING", acceptedAt, true));
        var mvc = MockMvcBuilders.standaloneSetup(new HealthScanController(service))
                .setControllerAdvice(new HealthAdvice()).build();

        try (MockedStatic<StpUtil> identity = mockStatic(StpUtil.class)) {
            identity.when(StpUtil::getTokenValue).thenReturn(TOKEN);
            mvc.perform(post("/api/admin/spaces/9/health-scans").header("X-Request-Id", REQUEST_ID))
                    .andExpect(status().isCreated())
                    .andExpect(header().string("Cache-Control", "no-store"))
                    .andExpect(jsonPath("$.data.scanId").value(SCAN_ID))
                    .andExpect(jsonPath("$.data.replayed").value(false));
            mvc.perform(post("/api/admin/spaces/9/health-scans").header("X-Request-Id", REQUEST_ID))
                    .andExpect(status().isOk())
                    .andExpect(header().string("Cache-Control", "no-store"))
                    .andExpect(jsonPath("$.data.status").value("RUNNING"))
                    .andExpect(jsonPath("$.data.replayed").value(true));
        }
    }

    @Test
    void unsupportedQueryAndInvalidSpaceAreRejectedBeforeAdmission() throws Exception {
        var service = mock(HealthScanCommandService.class);
        var mvc = MockMvcBuilders.standaloneSetup(new HealthScanController(service))
                .setControllerAdvice(new HealthAdvice()).build();

        mvc.perform(post("/api/admin/spaces/9/health-scans?limit=20").header("X-Request-Id", REQUEST_ID))
                .andExpect(status().isBadRequest())
                .andExpect(header().string("Cache-Control", "no-store"));
        verifyNoInteractions(service);

        assertThatThrownBy(() -> new HealthScanController(service).create("0", REQUEST_ID,
                new MockHttpServletRequest())).isInstanceOf(HealthFailure.class);
        verifyNoInteractions(service);
    }
}
