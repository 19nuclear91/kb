package com.zhishiku.kb.app.controller.topic;

import cn.dev33.satoken.stp.StpUtil;
import com.zhishiku.kb.app.config.ConversationPrivacyFilter;
import com.zhishiku.kb.app.config.GlobalExceptionHandler;
import com.zhishiku.kb.app.conversation.service.ConversationService;
import com.zhishiku.kb.app.conversation.service.TurnExecutionService;
import com.zhishiku.kb.app.conversation.web.ConversationController;
import com.zhishiku.kb.app.domain.vo.topic.TopicViews;
import com.zhishiku.kb.app.service.topic.TopicWorkspaceService;
import com.zhishiku.kb.common.domain.dto.topic.TopicProtocol;
import com.zhishiku.kb.common.security.IdentityException;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class TopicControllerTest {
    @Test
    void staticRoutesStrictInputNoStoreAndMatchingReplayWorkWithoutListener() throws Exception {
        var service = mock(TopicWorkspaceService.class);
        var mvc = MockMvcBuilders.standaloneSetup(new TopicController(service),
                        new ConversationController(mock(ConversationService.class), mock(TurnExecutionService.class)))
                .setControllerAdvice(new GlobalExceptionHandler()).addFilters(new ConversationPrivacyFilter()).build();
        when(service.options(1)).thenReturn(new TopicViews.Options(TopicProtocol.VERSION, false, 5, 50));
        when(service.create(eq(1L), any())).thenReturn(new TopicViews.Created(TopicProtocol.VERSION, "9223372036854775807", false),
                new TopicViews.Created(TopicProtocol.VERSION, "9223372036854775807", true));
        try (var auth = mockStatic(StpUtil.class)) {
            auth.when(StpUtil::getLoginIdAsLong).thenReturn(1L);
            mvc.perform(get("/api/conversations/topic-options")).andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.enabled").value(false)).andExpect(header().string("Cache-Control", "no-store"));
            String body = "{\"requestId\":\"r\",\"scopeType\":\"SPACES\",\"spaceIds\":[\"1\"]}";
            mvc.perform(post("/api/conversations/topics").contentType("application/json").content(body))
                    .andExpect(status().isCreated()).andExpect(jsonPath("$.data.conversationId").value("9223372036854775807"));
            mvc.perform(post("/api/conversations/topics").contentType("application/json").content(body))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.data.replayed").value(true));
            mvc.perform(post("/api/conversations/topics").contentType("application/json").content(" ".repeat(16385)))
                    .andExpect(status().isPayloadTooLarge()).andExpect(header().string("Cache-Control", "no-store"));
            mvc.perform(post("/api/conversations/topics?keyword=hidden").contentType("application/json").content(body))
                    .andExpect(status().isBadRequest()).andExpect(header().string("Cache-Control", "no-store"));
            mvc.perform(patch("/api/conversations/9/topic-scope").contentType("application/json").content(body))
                    .andExpect(status().isMethodNotAllowed()).andExpect(header().string("Cache-Control", "no-store"));
            when(service.options(1)).thenThrow(IdentityException.passwordChangeRequired("private"));
            mvc.perform(get("/api/conversations/topic-options")).andExpect(status().isForbidden())
                    .andExpect(header().string("Cache-Control", "no-store"));
            auth.when(StpUtil::getLoginIdAsLong).thenThrow(IdentityException.unauthorized("private"));
            mvc.perform(get("/api/conversations/topic-options")).andExpect(status().isUnauthorized())
                    .andExpect(header().string("Cache-Control", "no-store"));
        }
    }
}
