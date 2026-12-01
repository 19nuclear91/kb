package com.zhishiku.kb.ai.service.impl.conflict;

import com.fasterxml.jackson.core.JsonFactory;
import com.fasterxml.jackson.core.StreamReadFeature;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.zhishiku.kb.ai.chat.AiProperties;
import com.zhishiku.kb.ai.service.conflict.ConflictPermitClient;
import com.zhishiku.kb.common.domain.dto.conflict.ConflictProtocol;
import com.zhishiku.kb.common.domain.dto.conflict.ConflictRequestSignature;
import io.micrometer.observation.ObservationRegistry;
import io.netty.channel.ChannelOption;
import org.springframework.core.io.buffer.DataBufferUtils;
import org.springframework.http.MediaType;
import org.springframework.http.client.reactive.ReactorClientHttpConnector;
import org.springframework.stereotype.Component;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Mono;
import reactor.netty.http.client.HttpClient;

import java.net.URI;
import java.time.Clock;
import java.time.Duration;
import java.util.List;

/** 向 app 发送最小许可核验；出站请求不含用户令牌或 Cookie。 */
@Component
public class ConflictAppClient implements ConflictPermitClient {
    private static final String PATH = ConflictProtocol.ROOT + "permit";
    private static final int RESPONSE_LIMIT = 4096;
    private static final ObjectMapper JSON = new ObjectMapper(JsonFactory.builder()
            .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION).build())
            .registerModule(new com.fasterxml.jackson.datatype.jsr310.JavaTimeModule())
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);

    private final AiProperties ai;
    private final String secret;
    private final WebClient client;

    public ConflictAppClient(AiProperties ai, com.zhishiku.kb.ai.config.KnowledgeConflictProperties properties) {
        this.ai = ai;
        secret = properties.getSecret();
        var http = HttpClient.create().followRedirect(false).disableRetry(true).wiretap(false)
                .option(ChannelOption.CONNECT_TIMEOUT_MILLIS, 2000);
        client = WebClient.builder().clientConnector(new ReactorClientHttpConnector(http))
                .defaultHeaders(headers -> headers.clear()).defaultCookies(cookies -> cookies.clear())
                .filters(List::clear).observationRegistry(ObservationRegistry.NOOP).build();
    }

    @Override
    public Mono<ConflictProtocol.PermitResult> check(ConflictProtocol.PermitCheck input) {
        return Mono.defer(() -> {
            URI target = target();
            byte[] body;
            try {
                body = JSON.writeValueAsBytes(input);
            } catch (Exception invalid) {
                return Mono.error(unavailable());
            }
            var signature = ConflictRequestSignature.sign(secret, "kb-ai", "POST", PATH, body, Clock.systemUTC());
            return client.post().uri(target).contentType(MediaType.APPLICATION_JSON)
                    .headers(headers -> {
                        headers.set("X-Conflict-Protocol", signature.protocolVersion());
                        headers.set("X-Service-Caller", signature.caller());
                        headers.set("X-Service-Timestamp", Long.toString(signature.timestamp()));
                        headers.set("X-Service-Nonce", signature.nonce());
                        headers.set("X-Service-Signature", signature.signature());
                        headers.setAccept(List.of(MediaType.APPLICATION_JSON));
                    }).bodyValue(body).exchangeToMono(response -> {
                        if (response.statusCode().value() != 200) {
                            return response.releaseBody().then(Mono.error(unavailable()));
                        }
                        return DataBufferUtils.join(response.bodyToFlux(org.springframework.core.io.buffer.DataBuffer.class),
                                        RESPONSE_LIMIT)
                                .switchIfEmpty(Mono.error(unavailable()))
                                .flatMap(buffer -> {
                                    try {
                                        byte[] bytes = new byte[buffer.readableByteCount()];
                                        buffer.read(bytes);
                                        return Mono.fromCallable(() -> JSON.readValue(bytes,
                                                ConflictProtocol.PermitResult.class));
                                    } catch (RuntimeException malformed) {
                                        return Mono.error(unavailable());
                                    } finally {
                                        DataBufferUtils.release(buffer);
                                    }
                                });
                    }).timeout(Duration.ofSeconds(4)).onErrorMap(error -> unavailable());
        });
    }

    private URI target() {
        try {
            URI base = URI.create(ai.appBaseUrl());
            if (!base.isAbsolute() || base.getHost() == null || base.getUserInfo() != null
                    || base.getRawQuery() != null || base.getRawFragment() != null
                    || (!"http".equals(base.getScheme()) && !"https".equals(base.getScheme()))) {
                throw unavailable();
            }
            return base.resolve(PATH);
        } catch (RuntimeException invalid) {
            throw unavailable();
        }
    }

    private static IllegalStateException unavailable() {
        return new IllegalStateException("冲突检查许可暂不可用");
    }
}
