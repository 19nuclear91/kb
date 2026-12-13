package com.zhishiku.kb.app.controller.health;

import com.zhishiku.kb.app.domain.vo.health.KnowledgeHealthInsightsVo;
import com.zhishiku.kb.app.service.health.HealthFailure;
import com.zhishiku.kb.app.service.health.HealthInsightsReadService;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.hamcrest.Matchers.nullValue;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class HealthInsightsControllerTest {
    @Test
    void successUsesSeparateInsightsContractAndNoStore() throws Exception {
        var service = mock(HealthInsightsReadService.class);
        var controller = new HealthInsightsController(service);
        var page = new KnowledgeHealthInsightsVo("KNOWLEDGE_HEALTH_INSIGHTS_V1", "9",
                OffsetDateTime.parse("2026-12-12T03:00:00Z"), LocalDate.of(2026, 12, 12), "Asia/Shanghai",
                new KnowledgeHealthInsightsVo.DateWindow(LocalDate.of(2026, 9, 14), LocalDate.of(2026, 12, 12), 90),
                "17", new KnowledgeHealthInsightsVo.Score(KnowledgeHealthInsightsVo.ScoreStatus.AVAILABLE,
                new BigDecimal("87.5"), KnowledgeHealthInsightsVo.CoverageGrade.PARTIAL, "固定说明"),
                List.of(new KnowledgeHealthInsightsVo.Topic("31", "主题甲", true, "5", "2")));
        when(service.read(9)).thenReturn(page);
        var mvc = MockMvcBuilders.standaloneSetup(controller).setControllerAdvice(new HealthAdvice()).build();

        mvc.perform(get("/api/admin/spaces/9/health-insights"))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.data.definitionVersion").value("KNOWLEDGE_HEALTH_INSIGHTS_V1"))
                .andExpect(jsonPath("$.data.topicCatalogRevision").value("17"))
                .andExpect(jsonPath("$.data.score.value").value(87.5))
                .andExpect(jsonPath("$.data.score.applicabilityCoverage").value("PARTIAL"))
                .andExpect(jsonPath("$.data.topics[0].questionCount").value("5"));
    }

    @Test
    void invalidPathAndUnsupportedQueryAreRejectedBeforeServiceCall() throws Exception {
        var service = mock(HealthInsightsReadService.class);
        var controller = new HealthInsightsController(service);
        var request = new MockHttpServletRequest();
        request.addParameter("limit", "20");

        assertThatThrownBy(() -> controller.read("0", new MockHttpServletRequest()))
                .isInstanceOf(HealthFailure.class);
        assertThatThrownBy(() -> controller.read("9", request)).isInstanceOf(HealthFailure.class);
        verifyNoInteractions(service);

        var mvc = MockMvcBuilders.standaloneSetup(controller).setControllerAdvice(new HealthAdvice()).build();
        mvc.perform(get("/api/admin/spaces/9/health-insights?limit=20"))
                .andExpect(status().isBadRequest()).andExpect(header().string("Cache-Control", "no-store"));
        mvc.perform(get("/api/admin/spaces/0/health-insights"))
                .andExpect(status().isBadRequest()).andExpect(header().string("Cache-Control", "no-store"));
        verifyNoInteractions(service);
    }

    @Test
    void failuresUseFixedRadarAdviceAndExplicitArchiveReason() throws Exception {
        var service = mock(HealthInsightsReadService.class);
        when(service.read(eq(9L))).thenThrow(new HealthFailure(409, "SPACE_ARCHIVED"));
        var mvc = MockMvcBuilders.standaloneSetup(new HealthInsightsController(service))
                .setControllerAdvice(new HealthAdvice()).build();

        mvc.perform(get("/api/admin/spaces/9/health-insights"))
                .andExpect(status().isConflict())
                .andExpect(header().string("X-Kb-Health-Error", "SPACE_ARCHIVED"))
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.data").value(nullValue()))
                .andExpect(jsonPath("$.ok").value(false));
    }
}
