package com.zhishiku.kb.app.service.impl.conflict;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.ObjectReader;
import com.zhishiku.kb.app.config.KnowledgeConflictProperties;
import com.zhishiku.kb.common.api.LimitedResponseBody;
import com.zhishiku.kb.common.domain.dto.conflict.ConflictProtocol;
import com.zhishiku.kb.common.domain.dto.conflict.ConflictRequestSignature;
import jakarta.annotation.PreDestroy;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.TimeUnit;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;

/** 只向配置的 AI 地址发送已提交的原执行，禁止重定向和业务重试。 */
@Component
@ConditionalOnProperty(prefix = "kb.document-conflict", name = "enabled", havingValue = "true")
public class ConflictAiClient {
    private final KnowledgeConflictProperties properties;
    private final Supplier<HttpClient> clients;
    private final Clock clock;
    private final Set<HttpClient> active = ConcurrentHashMap.newKeySet();
    private volatile boolean closed;
    private final URI endpoint;
    private final ObjectReader outcomes;
    private final ObjectReader settlements;
    private final ObjectMapper json;

    @Autowired
    public ConflictAiClient(KnowledgeConflictProperties properties, ObjectMapper json) {
        this(properties, json, () -> HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1)
                .connectTimeout(Duration.ofSeconds(2)).followRedirects(HttpClient.Redirect.NEVER).build(), Clock.systemUTC());
    }

    ConflictAiClient(KnowledgeConflictProperties properties, ObjectMapper json, Supplier<HttpClient> clients, Clock clock) {
        this.properties = properties;
        this.clients = clients;
        this.clock = clock;
        this.json = json;
        URI base = URI.create(properties.getAiBaseUrl() == null ? "" : properties.getAiBaseUrl());
        if (base.getHost() == null || base.getRawUserInfo() != null || base.getRawQuery() != null
                || base.getRawFragment() != null || !("https".equals(base.getScheme()) || "http".equals(base.getScheme()))) {
            throw new IllegalStateException("冲突检查 AI 地址无效");
        }
        endpoint = base.resolve(ConflictProtocol.ROOT + "run");
        outcomes = json.readerFor(ConflictProtocol.Outcome.class).with(JsonParser.Feature.STRICT_DUPLICATE_DETECTION)
                .with(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, DeserializationFeature.FAIL_ON_TRAILING_TOKENS);
        settlements = json.readerFor(ConflictProtocol.Settlement.class).with(JsonParser.Feature.STRICT_DUPLICATE_DETECTION)
                .with(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, DeserializationFeature.FAIL_ON_TRAILING_TOKENS);
    }

    public ConflictProtocol.Outcome run(byte[] body, Instant deadline) {
        return exchange(endpoint, body, deadline, outcomes);
    }

    public ConflictProtocol.Settlement settle(ConflictProtocol.Settle command) {
        try {
            return exchange(endpoint.resolve(ConflictProtocol.ROOT + "settle"), json.writeValueAsBytes(command),
                    clock.instant().plusSeconds(4), settlements);
        } catch (com.fasterxml.jackson.core.JsonProcessingException invalid) {
            throw new IllegalStateException("原用量编码失败");
        }
    }

    private <T> T exchange(URI target, byte[] body, Instant deadline, ObjectReader reader) {
        Duration remaining = Duration.between(clock.instant(), deadline);
        if (closed || remaining.isNegative() || remaining.isZero() || body.length > properties.getRequestBytesLimit()) {
            throw new IllegalStateException("比较对发送条件已失效");
        }
        var signature = ConflictRequestSignature.sign(properties.getSecret(), "kb-app", "POST", target.getRawPath(),
                body, clock);
        var request = HttpRequest.newBuilder(target).timeout(remaining).header("Content-Type", "application/json")
                .header("X-Conflict-Protocol", signature.protocolVersion()).header("X-Service-Caller", signature.caller())
                .header("X-Service-Timestamp", Long.toString(signature.timestamp())).header("X-Service-Nonce", signature.nonce())
                .header("X-Service-Signature", signature.signature()).POST(HttpRequest.BodyPublishers.ofByteArray(body)).build();
        var http = clients.get();
        active.add(http);
        try {
            if (closed) {
                throw new IllegalStateException("冲突检查执行已停止");
            }
            var pending = http.sendAsync(request, info -> new LimitedResponseBody(properties.getResultBytesLimit()));
            var response = pending.get(Math.max(1, remaining.toMillis()), TimeUnit.MILLISECONDS);
            if (response.statusCode() != 200) {
                throw new IllegalStateException("冲突检查执行响应未确认");
            }
            return reader.readValue(response.body());
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("冲突检查执行已中断");
        } catch (Exception failure) {
            throw new IllegalStateException("冲突检查执行响应未确认");
        } finally {
            terminate(http);
            active.remove(http);
        }
    }

    @PreDestroy
    public void close() {
        closed = true;
        active.forEach(HttpClient::shutdownNow);
    }

    private static void terminate(HttpClient http) {
        boolean interrupted = Thread.interrupted();
        http.shutdownNow();
        try {
            // 超时和关闭只是停止决定；原 app 工作线程在真实 HTTP 任务退出前继续占槽。
            while (true) {
                try {
                    if (http.awaitTermination(Duration.ofSeconds(1))) {
                        return;
                    }
                } catch (InterruptedException signal) {
                    interrupted = true;
                    http.shutdownNow();
                }
            }
        } finally {
            if (interrupted) {
                Thread.currentThread().interrupt();
            }
        }
    }
}
