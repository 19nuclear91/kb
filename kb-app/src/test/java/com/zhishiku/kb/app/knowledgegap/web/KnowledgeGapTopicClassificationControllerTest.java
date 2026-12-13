package com.zhishiku.kb.app.knowledgegap.web;

import com.zhishiku.kb.app.knowledgegap.model.KnowledgeGapTopicInputs;
import com.zhishiku.kb.app.knowledgegap.model.KnowledgeGapTopicViews;
import com.zhishiku.kb.app.knowledgegap.service.KnowledgeGapTopicClassificationService;
import com.zhishiku.kb.common.api.ApiException;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.time.Instant;
import java.util.List;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.hamcrest.Matchers.nullValue;

class KnowledgeGapTopicClassificationControllerTest {
    private final KnowledgeGapTopicClassificationService classifications =
            mock(KnowledgeGapTopicClassificationService.class);

    @Test
    void readsEnabledChoicesAndHistoryAndAcceptsAnExplicitClassificationClear() throws Exception {
        var mvc = MockMvcBuilders.standaloneSetup(new KnowledgeGapTopicClassificationController(classifications))
                .setControllerAdvice(new KnowledgeGapTopicAdvice()).build();
        Instant now = Instant.parse("2026-12-12T00:00:00Z");
        var topic = new KnowledgeGapTopicViews.Topic(9007199254740993L, "启用主题", true, 0, now, now);
        when(classifications.enabledTopics()).thenReturn(List.of(topic));
        when(classifications.classify(eq(11L), any(), eq("clear-classification")))
                .thenReturn(new KnowledgeGapTopicViews.ClassificationReceipt(11, null, 2, true, false));

        mvc.perform(get("/api/knowledge-gaps/topics"))
                .andExpect(status().isOk()).andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.data[0].topicId").value(9007199254740993L));
        mvc.perform(get("/api/knowledge-gaps/11/topic-history").param("limit", "5"))
                .andExpect(status().isOk()).andExpect(header().string("Cache-Control", "no-store"));
        mvc.perform(patch("/api/knowledge-gaps/11/topic").header("X-Request-Id", "clear-classification")
                        .contentType("application/json").content("{\"topicId\":null,\"expectedTopicRevision\":1}"))
                .andExpect(status().isOk()).andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.data.topicId").value(nullValue()))
                .andExpect(jsonPath("$.data.topicRevision").value(2));

        var classification = org.mockito.ArgumentCaptor.forClass(KnowledgeGapTopicInputs.Classification.class);
        verify(classifications).classify(eq(11L), classification.capture(), eq("clear-classification"));
        org.assertj.core.api.Assertions.assertThat(classification.getValue().topicId()).isNull();
        org.assertj.core.api.Assertions.assertThat(classification.getValue().expectedTopicRevision()).isEqualTo(1);
        verify(classifications).requireClassificationAccess(11L);
    }

    @Test
    void malformedClassificationAndUnauthorizedAccessFailBeforeCommandExecution() throws Exception {
        var mvc = MockMvcBuilders.standaloneSetup(new KnowledgeGapTopicClassificationController(classifications))
                .setControllerAdvice(new KnowledgeGapTopicAdvice()).build();

        for (String body : List.of("{}", "{\"topicId\":1}",
                "{\"topicId\":1.5,\"expectedTopicRevision\":0}",
                "{\"topicId\":1,\"expectedTopicRevision\":0,\"extra\":true}",
                "{\"topicId\":null,\"topicId\":2,\"expectedTopicRevision\":0}")) {
            mvc.perform(patch("/api/knowledge-gaps/11/topic").header("X-Request-Id", "request")
                            .contentType("application/json").content(body))
                    .andExpect(status().isBadRequest()).andExpect(header().string("Cache-Control", "no-store"));
        }
        mvc.perform(patch("/api/knowledge-gaps/11/topic?extra=1").header("X-Request-Id", "request")
                        .contentType("application/json").content("{\"topicId\":null,\"expectedTopicRevision\":0}"))
                .andExpect(status().isBadRequest()).andExpect(header().string("Cache-Control", "no-store"));
        doThrow(ApiException.forbidden("forbidden")).when(classifications).requireClassificationAccess(11L);
        mvc.perform(patch("/api/knowledge-gaps/11/topic").header("X-Request-Id", "request")
                        .contentType("application/json").content("{\"topicId\":null,\"expectedTopicRevision\":0}"))
                .andExpect(status().isForbidden()).andExpect(header().string("Cache-Control", "no-store"));

        verify(classifications, never()).classify(eq(11L), any(), any());
        verify(classifications, times(6)).requireClassificationAccess(11L);
    }
}
