package com.zhishiku.kb.app.controller.health;

import com.zhishiku.kb.app.domain.vo.health.HealthScanCandidatesVo;
import com.zhishiku.kb.app.domain.vo.health.HealthScanOverviewVo;
import com.zhishiku.kb.app.service.health.HealthFailure;
import com.zhishiku.kb.app.service.health.HealthScanReadService;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.time.OffsetDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class HealthScanReadControllerTest {
    @Test
    void overviewAndCandidatesHaveSeparateAvailabilityAndNoStoreResponses() throws Exception {
        var service = mock(HealthScanReadService.class);
        var now = OffsetDateTime.parse("2026-12-12T12:00:00+08:00");
        when(service.overview(9)).thenReturn(new HealthScanOverviewVo("9",
                new HealthScanOverviewVo.Attempt("scan-a", "RUNNING", now, now, null),
                new HealthScanOverviewVo.SuccessfulScan("scan-b", now.minusMinutes(1))));
        when(service.currentCandidates(9)).thenReturn(new HealthScanCandidatesVo("9", null, null, false, List.of()));
        var mvc = MockMvcBuilders.standaloneSetup(new HealthScanReadController(service))
                .setControllerAdvice(new HealthAdvice()).build();

        mvc.perform(get("/api/admin/spaces/9/health-scans"))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.data.latestAttempt.status").value("RUNNING"))
                .andExpect(jsonPath("$.data.latestSuccessfulScan.scanId").value("scan-b"));
        mvc.perform(get("/api/admin/spaces/9/health-scans/current/candidates"))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.data.available").value(false))
                .andExpect(jsonPath("$.data.candidates").isEmpty());
    }

    @Test
    void unsupportedQueryAndInvalidSpaceAreRejectedBeforeReading() throws Exception {
        var service = mock(HealthScanReadService.class);
        var mvc = MockMvcBuilders.standaloneSetup(new HealthScanReadController(service))
                .setControllerAdvice(new HealthAdvice()).build();

        mvc.perform(get("/api/admin/spaces/9/health-scans?scanId=other"))
                .andExpect(status().isBadRequest())
                .andExpect(header().string("Cache-Control", "no-store"));
        assertThatThrownBy(() -> new HealthScanReadController(service).overview("0",
                new org.springframework.mock.web.MockHttpServletRequest())).isInstanceOf(HealthFailure.class);
        verifyNoInteractions(service);
    }
}
