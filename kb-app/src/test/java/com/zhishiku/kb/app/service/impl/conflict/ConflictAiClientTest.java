package com.zhishiku.kb.app.service.impl.conflict;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.zhishiku.kb.app.config.KnowledgeConflictProperties;
import org.junit.jupiter.api.Test;

import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.concurrent.CompletableFuture;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ConflictAiClientTest {
    @Test
    @SuppressWarnings("unchecked")
    void sendsOnlyServiceIdentityAndWaitsForActualExitEvenOnUnknownResponse() throws Exception {
        var settings = new KnowledgeConflictProperties();
        settings.setAiBaseUrl("http://ai.invalid");
        settings.setSecret("test-service-secret-at-least-32-bytes");
        var now = Instant.parse("2026-12-01T12:00:00Z");
        var http = mock(HttpClient.class);
        when(http.awaitTermination(any())).thenReturn(false, true);
        when(http.sendAsync(any(HttpRequest.class), any(HttpResponse.BodyHandler.class))).thenAnswer(call -> {
            var request = call.getArgument(0, HttpRequest.class);
            assertThat(request.headers().firstValue("Authorization")).isEmpty();
            assertThat(request.headers().firstValue("Cookie")).isEmpty();
            assertThat(request.headers().firstValue("X-Service-Caller")).contains("kb-app");
            return CompletableFuture.failedFuture(new IllegalStateException("private upstream details"));
        });
        var client = new ConflictAiClient(settings, new ObjectMapper(), () -> http, Clock.fixed(now, ZoneOffset.UTC));
        assertThatThrownBy(() -> client.run("{}".getBytes(StandardCharsets.UTF_8), now.plusSeconds(60)))
                .hasMessage("冲突检查执行响应未确认").hasNoCause();
        verify(http).sendAsync(any(HttpRequest.class), any(HttpResponse.BodyHandler.class));
        verify(http).shutdownNow();
        verify(http, times(2)).awaitTermination(Duration.ofSeconds(1));
    }
}
