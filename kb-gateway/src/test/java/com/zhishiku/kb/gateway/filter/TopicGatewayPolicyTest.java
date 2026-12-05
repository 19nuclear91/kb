package com.zhishiku.kb.gateway.filter;

import cn.dev33.satoken.reactor.context.SaReactorSyncHolder;
import cn.dev33.satoken.stp.StpUtil;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.zhishiku.kb.common.api.ApiException;
import com.zhishiku.kb.common.domain.dto.topic.TopicProtocol;
import com.zhishiku.kb.gateway.auth.AuthenticationClient;
import com.zhishiku.kb.gateway.auth.CurrentIdentityFilter;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatusCode;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.web.server.MockServerWebExchange;
import reactor.core.publisher.Mono;

import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.when;

class TopicGatewayPolicyTest {
    @Test
    void capabilityHeaderPassesExactlyAndIsNeverInventedWhilePrivateInputsAreNotLogged() {
        var logger = (Logger) LoggerFactory.getLogger(InboundHeaderSanitizeFilter.class);
        var appender = new ListAppender<ILoggingEvent>();
        appender.start();
        logger.addAppender(appender);
        try {
            for (String version : new String[]{null, "1", "2", "1,1"}) {
                var request = MockServerHttpRequest.post("/api/conversations/topic-candidates/documents?private-keyword")
                        .header("X-User-Id", "private-identity").header("satoken", "private-token");
                if (version != null) {
                    request.header(TopicProtocol.CLIENT_HEADER, version);
                }
                var exchange = MockServerWebExchange.from(request.body("private-range-and-question"));
                var actual = new AtomicReference<String>();
                new InboundHeaderSanitizeFilter().filter(exchange, downstream -> {
                    actual.set(downstream.getRequest().getHeaders().getFirst(TopicProtocol.CLIENT_HEADER));
                    assertThat(downstream.getRequest().getHeaders().containsKey("X-User-Id")).isFalse();
                    assertThat(downstream.getRequest().getHeaders().getFirst("satoken")).isEqualTo("private-token");
                    return Mono.empty();
                }).block();
                assertThat(actual.get()).isEqualTo(version);
            }
            assertThat(appender.list).allSatisfy(event -> assertThat(event.getFormattedMessage())
                    .doesNotContain("private-", "topic-candidates", "documents", "satoken"));
        } finally {
            logger.detachAppender(appender);
            appender.stop();
        }
    }

    @Test
    void earlyIdentityAndDownstreamFailuresAreNoStoreWithoutStartingAnyServer() {
        var auth = mock(AuthenticationClient.class);
        when(auth.check(any())).thenReturn(Mono.error(ApiException.forbidden("private identity details")));
        var exchange = MockServerWebExchange.from(MockServerHttpRequest.post("/api/conversations/topics"));
        try (var holder = mockStatic(SaReactorSyncHolder.class); var tokens = mockStatic(StpUtil.class)) {
            tokens.when(StpUtil::getTokenValue).thenReturn("token");
            new ConversationResponsePolicy().filter(exchange, downstream -> new CurrentIdentityFilter(auth)
                    .filter(downstream, ignored -> Mono.error(new AssertionError("must reject")))).block();
        }
        assertThat(exchange.getResponse().getStatusCode().value()).isEqualTo(403);
        assertThat(exchange.getResponse().getHeaders().getCacheControl()).isEqualTo("no-store");
        assertThat(exchange.getResponse().getBodyAsString().block()).doesNotContain("private");
        for (int status : List.of(401, 413, 405, 429, 503)) {
            var failed = MockServerWebExchange.from(MockServerHttpRequest.post("/api/ai/conversations/9/turns"));
            new ConversationResponsePolicy().filter(failed, downstream -> {
                downstream.getResponse().setStatusCode(HttpStatusCode.valueOf(status));
                return Mono.empty();
            }).block();
            assertThat(failed.getResponse().getHeaders().getCacheControl()).isEqualTo("no-store");
        }
    }
}
