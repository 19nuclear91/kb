package com.zhishiku.kb.app.knowledgegap.web;

import com.zhishiku.kb.app.knowledgegap.model.KnowledgeGapTopicViews;
import com.zhishiku.kb.app.knowledgegap.service.KnowledgeGapTopicAccess;
import com.zhishiku.kb.app.knowledgegap.service.KnowledgeGapTopicCatalogService;
import com.zhishiku.kb.app.query.QueryException;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.time.Instant;
import java.util.List;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class KnowledgeGapTopicControllerTest {
    private final KnowledgeGapTopicAccess access = mock(KnowledgeGapTopicAccess.class);
    private final KnowledgeGapTopicCatalogService topics = mock(KnowledgeGapTopicCatalogService.class);

    @Test
    void readAndWriteRoutesUseNoStoreExactDtosAndIdempotentCreateStatuses() throws Exception {
        var mvc = MockMvcBuilders.standaloneSetup(new KnowledgeGapTopicController(access, topics))
                .setControllerAdvice(new KnowledgeGapTopicAdvice()).build();
        var createdAt = Instant.parse("2026-12-12T00:00:00Z");
        var topic = new KnowledgeGapTopicViews.Topic(9007199254740993L, "规范主题", true, 0, createdAt, createdAt);
        when(topics.list()).thenReturn(List.of(topic));
        when(topics.create(any(), eq("create-id"))).thenReturn(
                new KnowledgeGapTopicViews.Receipt(topic.topicId(), 0, false),
                new KnowledgeGapTopicViews.Receipt(topic.topicId(), 0, true));
        when(topics.rename(eq(topic.topicId()), any(), eq("rename-id")))
                .thenReturn(new KnowledgeGapTopicViews.Receipt(topic.topicId(), 1, false));
        when(topics.setEnabled(eq(topic.topicId()), any(), eq("disable-id")))
                .thenReturn(new KnowledgeGapTopicViews.Receipt(topic.topicId(), 2, false));

        mvc.perform(get("/api/admin/knowledge-gap-topics"))
                .andExpect(status().isOk()).andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.data[0].topicId").value(9007199254740993L))
                .andExpect(jsonPath("$.data[0].name").value("规范主题"));
        mvc.perform(post("/api/admin/knowledge-gap-topics").header("X-Request-Id", "create-id")
                        .contentType("application/json").content("{\"name\":\"规范主题\"}"))
                .andExpect(status().isCreated()).andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.data.replayed").value(false));
        mvc.perform(post("/api/admin/knowledge-gap-topics").header("X-Request-Id", "create-id")
                        .contentType("application/json").content("{\"name\":\"规范主题\"}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.replayed").value(true));
        mvc.perform(put("/api/admin/knowledge-gap-topics/9007199254740993").header("X-Request-Id", "rename-id")
                        .contentType("application/json").content("{\"name\":\"改名主题\",\"expectedVersion\":0}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.resultVersion").value(1));
        mvc.perform(patch("/api/admin/knowledge-gap-topics/9007199254740993/enabled").header("X-Request-Id", "disable-id")
                        .contentType("application/json").content("{\"enabled\":false,\"expectedVersion\":1}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.resultVersion").value(2));

        verify(access, times(5)).requireManage();
        verify(topics).rename(eq(9007199254740993L), any(), eq("rename-id"));
        verify(topics).setEnabled(eq(9007199254740993L), any(), eq("disable-id"));
    }

    @Test
    void unknownDuplicateMalformedAndQueryInputsFailWithoutCallingServices() throws Exception {
        var mvc = MockMvcBuilders.standaloneSetup(new KnowledgeGapTopicController(access, topics))
                .setControllerAdvice(new KnowledgeGapTopicAdvice()).build();
        for (String body : List.of("{\"name\":\"名称\",\"unknown\":true}",
                "{\"name\":\"名称\",\"name\":\"重复键\"}", "{\"name\":1}", "{} {}")) {
            mvc.perform(post("/api/admin/knowledge-gap-topics").header("X-Request-Id", "request")
                            .contentType("application/json").content(body))
                    .andExpect(status().isBadRequest()).andExpect(header().string("Cache-Control", "no-store"));
        }
        mvc.perform(get("/api/admin/knowledge-gap-topics?nameQuery=private"))
                .andExpect(status().isBadRequest()).andExpect(header().string("Cache-Control", "no-store"));
        mvc.perform(post("/api/admin/knowledge-gap-topics").header("X-Request-Id", "first", "second")
                        .contentType("application/json").content("{\"name\":\"名称\"}"))
                .andExpect(status().isBadRequest()).andExpect(header().string("Cache-Control", "no-store"));
        mvc.perform(post("/api/admin/knowledge-gap-topics").header("X-Request-Id", "request")
                        .contentType("application/json").content(" ".repeat(KnowledgeGapTopicInput.MAX_BODY_BYTES + 1)))
                .andExpect(status().isPayloadTooLarge()).andExpect(header().string("Cache-Control", "no-store"));
        verifyNoInteractions(topics);
    }

    @Test
    void lackOfTopicManagePermissionIsRejectedBeforeDirectoryReadOrWrite() throws Exception {
        when(access.requireManage()).thenThrow(QueryException.forbidden());
        var mvc = MockMvcBuilders.standaloneSetup(new KnowledgeGapTopicController(access, topics))
                .setControllerAdvice(new KnowledgeGapTopicAdvice()).build();

        mvc.perform(get("/api/admin/knowledge-gap-topics"))
                .andExpect(status().isForbidden()).andExpect(header().string("Cache-Control", "no-store"));
        mvc.perform(post("/api/admin/knowledge-gap-topics").header("X-Request-Id", "request")
                        .contentType("application/json").content("{\"name\":\"未授权\"}"))
                .andExpect(status().isForbidden()).andExpect(header().string("Cache-Control", "no-store"));
        verifyNoInteractions(topics);
    }
}
