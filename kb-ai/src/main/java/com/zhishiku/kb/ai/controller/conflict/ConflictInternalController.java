package com.zhishiku.kb.ai.controller.conflict;

import com.fasterxml.jackson.core.JsonFactory;
import com.fasterxml.jackson.core.StreamReadFeature;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.zhishiku.kb.ai.config.KnowledgeConflictProperties;
import com.zhishiku.kb.ai.service.impl.conflict.ConflictInference;
import com.zhishiku.kb.ai.service.conflict.ConflictQuota;
import com.zhishiku.kb.common.domain.dto.conflict.ConflictProtocol;
import com.zhishiku.kb.common.domain.dto.conflict.ConflictRequestSignature;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.annotation.PostConstruct;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.data.redis.core.ReactiveStringRedisTemplate;
import org.springframework.core.io.buffer.DataBuffer;
import org.springframework.core.io.buffer.DataBufferUtils;
import org.springframework.core.io.buffer.DataBufferLimitException;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.server.reactive.ServerHttpRequest;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;

import java.time.Clock;
import java.time.Duration;
import java.util.Set;

/** 只接受独立冲突用途签名的 app 内部请求，不暴露给浏览器或模型凭据。 */
@RestController
@ConditionalOnProperty(prefix = "kb.document-conflict", name = "enabled", havingValue = "true")
@Tag(name = "冲突检查内部执行", description = "AI 服务的单对运行、停止与原结算核对入口")
public class ConflictInternalController {
    private static final ObjectMapper JSON = new ObjectMapper(JsonFactory.builder()
            .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION).build())
            .registerModule(new com.fasterxml.jackson.datatype.jsr310.JavaTimeModule())
            .disable(DeserializationFeature.ACCEPT_FLOAT_AS_INT)
            .enable(DeserializationFeature.FAIL_ON_NULL_FOR_PRIMITIVES)
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);

    private final ObjectProvider<ConflictInference> inference;
    private final ReactiveStringRedisTemplate redis;
    private final KnowledgeConflictProperties properties;
    private final Clock clock;
    private final ConflictQuota quota;

    @Autowired
    public ConflictInternalController(ObjectProvider<ConflictInference> inference,
                                      ReactiveStringRedisTemplate redis,
                                      KnowledgeConflictProperties properties, ConflictQuota quota) {
        this(inference, redis, properties, Clock.systemUTC(), quota);
    }

    ConflictInternalController(ObjectProvider<ConflictInference> inference, ReactiveStringRedisTemplate redis,
                               KnowledgeConflictProperties properties, Clock clock, ConflictQuota quota) {
        this.inference = inference;
        this.redis = redis;
        this.properties = properties;
        this.clock = clock;
        this.quota = quota;
    }

    @PostConstruct
    void validateConfiguration() {
        properties.validate();
    }

    @PostMapping(path = ConflictProtocol.ROOT + "{operation}", consumes = MediaType.APPLICATION_JSON_VALUE,
            produces = MediaType.APPLICATION_JSON_VALUE)
    @Operation(summary = "执行冲突检查内部动作", description = "用途 HMAC 覆盖精确路径和原始请求体；不接受会话令牌、Cookie 或转发身份。",
            parameters = @Parameter(name = "operation", required = true, description = "run、stop 或 settle"),
            requestBody = @io.swagger.v3.oas.annotations.parameters.RequestBody(required = true,
                    content = @Content(schema = @Schema(oneOf = {ConflictProtocol.Run.class,
                            ConflictProtocol.Stop.class, ConflictProtocol.Settle.class}))))
    @ApiResponse(responseCode = "200", description = "run返回原执行结果，settle返回原结算回执，stop返回是否已向原执行发送停止信号",
            content = @Content(schema = @Schema(oneOf = {ConflictProtocol.Outcome.class, ConflictProtocol.Settlement.class, Boolean.class})))
    @ApiResponse(responseCode = "400", description = "方法、路径、请求或 JSON 结构无效")
    @ApiResponse(responseCode = "403", description = "用途签名、调用方或一次性 nonce 无效")
    @ApiResponse(responseCode = "413", description = "内部请求超过固定材料边界")
    @ApiResponse(responseCode = "503", description = "AI 或依赖暂不可用")
    public Mono<ResponseEntity<?>> handle(
            @Parameter(name = "operation", required = true, description = "内部动作代码",
                    schema = @Schema(allowableValues = {"run", "stop", "settle"}))
            @PathVariable
            String operation,
            ServerHttpRequest request) {
        String path = request.getURI().getRawPath();
        int limit = "run".equals(operation) ? ConflictProtocol.MATERIAL_LIMIT_BYTES : 4096;
        if (!Set.of("run", "stop", "settle").contains(operation) || request.getURI().getRawQuery() != null
                || !"POST".equals(request.getMethod().name())
                || !path.equals(ConflictProtocol.ROOT + operation)) {
            return Mono.just(noStore(400, null));
        }
        return DataBufferUtils.join(request.getBody(), limit).map(buffer -> read(buffer))
                .flatMap(body -> Mono.<ResponseEntity<?>>fromCallable(() -> dispatch(operation, path, body, request))
                        .subscribeOn(Schedulers.boundedElastic()))
                .switchIfEmpty(Mono.<ResponseEntity<?>>just(noStore(400, null)))
                .onErrorResume(BodyLimitFailure.class, error -> Mono.<ResponseEntity<?>>just(noStore(413, null)))
                .onErrorResume(DataBufferLimitException.class, error -> Mono.<ResponseEntity<?>>just(noStore(413, null)))
                .onErrorResume(SecurityException.class, error -> Mono.<ResponseEntity<?>>just(noStore(403, null)))
                .onErrorResume(error -> Mono.<ResponseEntity<?>>just(noStore(503, null)));
    }

    private byte[] read(DataBuffer buffer) {
        try {
            byte[] body = new byte[buffer.readableByteCount()];
            buffer.read(body);
            if (body.length > ConflictProtocol.MATERIAL_LIMIT_BYTES) {
                throw new BodyLimitFailure();
            }
            return body;
        } finally {
            DataBufferUtils.release(buffer);
        }
    }

    private ResponseEntity<?> dispatch(String operation, String path, byte[] body, ServerHttpRequest request) {
        var headers = new ConflictRequestSignature.Headers(request.getHeaders().getFirst("X-Conflict-Protocol"),
                request.getHeaders().getFirst("X-Service-Caller"),
                parseLong(request.getHeaders().getFirst("X-Service-Timestamp")),
                request.getHeaders().getFirst("X-Service-Nonce"),
                request.getHeaders().getFirst("X-Service-Signature"));
        ConflictRequestSignature.verify(properties.getSecret(), "kb-app", "POST", path, body, headers,
                clock, properties.getSignatureWindowSeconds(), properties.getNonceTtlSeconds(),
                (caller, nonce, ttl) -> Boolean.TRUE.equals(redis.opsForValue().setIfAbsent(
                        "kb:document-conflict:nonce:" + caller + ":" + nonce, "1", Duration.ofSeconds(ttl))
                        .block(Duration.ofSeconds(3))));
        try {
            return switch (operation) {
                case "run" -> run(body);
                case "stop" -> stop(body);
                case "settle" -> noStore(200, quota.settle(JSON.readValue(body, ConflictProtocol.Settle.class)));
                default -> noStore(400, null);
            };
        } catch (com.fasterxml.jackson.core.JsonProcessingException invalid) {
            return noStore(400, null);
        } catch (IllegalArgumentException invalid) {
            return noStore(400, null);
        } catch (Exception unavailable) {
            return noStore(503, null);
        }
    }

    private ResponseEntity<?> run(byte[] body) throws Exception {
        ConflictProtocol.Run command = JSON.readValue(body, ConflictProtocol.Run.class);
        if (command.executionId() == null || command.generation() <= 0 || command.departmentId() <= 0
                || command.deadline() == null || command.deadline().isAfter(clock.instant().plusSeconds(60))
                || command.main() == null || command.reference() == null) {
            return noStore(400, null);
        }
        var engine = inference.getIfAvailable();
        if (engine == null) {
            return noStore(200, unavailable("MODEL_UNAVAILABLE"));
        }
        long remaining = command.deadline().toEpochMilli() - clock.millis();
        if (remaining <= 0) {
            return noStore(200, unavailable("TIMEOUT"));
        }
        var outcome = engine.run(command).block(Duration.ofMillis(Math.min(remaining + 5000, 65000)));
        if (outcome == null) {
            return noStore(503, null);
        }
        byte[] result = JSON.writeValueAsBytes(outcome);
        if (result.length > ConflictProtocol.RESULT_LIMIT_BYTES) {
            return noStore(200, new ConflictProtocol.Outcome(com.zhishiku.kb.common.enums.conflict.ConflictAnalysisStatus.FAILED,
                    "OUTPUT_TRUNCATED", outcome.usageStatus(), outcome.promptTokens(), outcome.completionTokens(), null));
        }
        return noStore(200, outcome);
    }

    private ResponseEntity<?> stop(byte[] body) throws Exception {
        ConflictProtocol.Stop command = JSON.readValue(body, ConflictProtocol.Stop.class);
        if (command.executionId() == null || command.generation() <= 0) {
            return noStore(400, null);
        }
        var engine = inference.getIfAvailable();
        return noStore(200, engine != null && engine.stop(command));
    }

    private static ConflictProtocol.Outcome unavailable(String reason) {
        return new ConflictProtocol.Outcome(com.zhishiku.kb.common.enums.conflict.ConflictAnalysisStatus.UNAVAILABLE,
                reason, com.zhishiku.kb.common.enums.conflict.ConflictUsageStatus.NOT_INVOKED,
                null, null, null);
    }

    private static long parseLong(String value) {
        try {
            return Long.parseLong(value);
        } catch (RuntimeException invalid) {
            throw new SecurityException("内部签名无效");
        }
    }

    private static ResponseEntity<?> noStore(int status, Object body) {
        return ResponseEntity.status(status).cacheControl(CacheControl.noStore()).contentType(MediaType.APPLICATION_JSON)
                .body(body);
    }

    private static final class BodyLimitFailure extends RuntimeException {
        private BodyLimitFailure() {
            super("内部请求超过容量限制", null, false, false);
        }
    }
}
