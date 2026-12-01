package com.zhishiku.kb.app.controller.conflict;

import com.fasterxml.jackson.core.JsonFactory;
import com.fasterxml.jackson.core.StreamReadFeature;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.zhishiku.kb.app.enums.conflict.ConflictErrorCode;
import com.zhishiku.kb.app.mapper.conflict.KnowledgeConflictMapper;
import com.zhishiku.kb.app.service.impl.conflict.ConflictAccessFailure;
import com.zhishiku.kb.app.service.impl.conflict.ConflictPreflightFailure;
import com.zhishiku.kb.app.service.impl.conflict.ConflictPreflightService;
import com.zhishiku.kb.common.domain.dto.conflict.ConflictProtocol;
import com.zhishiku.kb.common.domain.dto.conflict.ConflictRequestSignature;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.io.IOException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Set;

/** AI 已签名内部执行许可入口，不接受或延续用户会话令牌。 */
@RestController
@ConditionalOnProperty(prefix = "kb.document-conflict", name = "enabled", havingValue = "true")
@RequestMapping(path = "/internal/knowledge-conflicts", produces = MediaType.APPLICATION_JSON_VALUE)
@Tag(name = "冲突检查内部许可", description = "供 AI 服务重核原执行、认证代次及当前来源资格")
public class ConflictInternalController {
    private static final int BODY_LIMIT = 4096;
    private static final ObjectMapper JSON = new ObjectMapper(JsonFactory.builder()
            .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION).build())
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);

    private final ConflictPreflightService preflight;
    private final KnowledgeConflictMapper mapper;
    private final StringRedisTemplate redis;
    private final String secret;
    private final int signatureWindowSeconds;
    private final int nonceTtlSeconds;
    private final Clock clock;

    @Autowired
    public ConflictInternalController(ConflictPreflightService preflight, KnowledgeConflictMapper mapper,
                                      StringRedisTemplate redis,
                                      @Value("${kb.document-conflict.secret:}")
                                      String secret,
                                      @Value("${kb.document-conflict.signature-window-seconds:30}")
                                      int signatureWindowSeconds,
                                      @Value("${kb.document-conflict.nonce-ttl-seconds:90}")
                                      int nonceTtlSeconds) {
        this(preflight, mapper, redis, secret, signatureWindowSeconds, nonceTtlSeconds, Clock.systemUTC());
    }

    ConflictInternalController(ConflictPreflightService preflight, KnowledgeConflictMapper mapper,
                               StringRedisTemplate redis, String secret, int signatureWindowSeconds,
                               int nonceTtlSeconds, Clock clock) {
        this.preflight = preflight;
        this.mapper = mapper;
        this.redis = redis;
        this.secret = secret;
        this.signatureWindowSeconds = signatureWindowSeconds;
        this.nonceTtlSeconds = nonceTtlSeconds;
        this.clock = clock;
    }

    @PostMapping(path = "/{operation}", consumes = MediaType.APPLICATION_JSON_VALUE)
    @Operation(summary = "核对冲突检查内部执行", description = "仅接受 AI 的用途签名许可核验；请求不包含会话令牌、Cookie 或正文资料。",
            parameters = @Parameter(name = "operation", required = true, description = "内部动作；许可核验固定为 permit"),
            requestBody = @io.swagger.v3.oas.annotations.parameters.RequestBody(required = true,
                    content = @Content(schema = @Schema(implementation = ConflictProtocol.PermitCheck.class))))
    @ApiResponse(responseCode = "200", description = "原执行当前许可状态", useReturnTypeSchema = true)
    @ApiResponse(responseCode = "400", description = "内部路径或请求结构无效")
    @ApiResponse(responseCode = "403", description = "内部签名、调用方或 nonce 无效")
    @ApiResponse(responseCode = "413", description = "内部请求超过 4 KiB")
    @ApiResponse(responseCode = "503", description = "身份、授权或数据依赖暂不可用")
    public ResponseEntity<ConflictProtocol.PermitResult> permit(
            @Parameter(name = "operation", required = true, description = "必须为 permit", example = "permit")
            @PathVariable
            String operation,
            HttpServletRequest request) {
        String path = request.getRequestURI();
        try {
            if (!"permit".equals(operation) || request.getQueryString() != null
                    || !ConflictProtocol.ROOT.concat("permit").equals(path)) {
                return response(400, false, "DEPENDENCY_UNAVAILABLE");
            }
            byte[] body = request.getInputStream().readNBytes(BODY_LIMIT + 1);
            if (body.length > BODY_LIMIT) {
                return response(413, false, "DEPENDENCY_UNAVAILABLE");
            }
            var headers = new ConflictRequestSignature.Headers(request.getHeader("X-Conflict-Protocol"),
                    request.getHeader("X-Service-Caller"),
                    Long.parseLong(request.getHeader("X-Service-Timestamp")),
                    request.getHeader("X-Service-Nonce"), request.getHeader("X-Service-Signature"));
            ConflictRequestSignature.verify(secret, "kb-ai", request.getMethod(), path, body, headers, clock,
                    signatureWindowSeconds, nonceTtlSeconds, (caller, nonce, ttl) -> Boolean.TRUE.equals(
                            redis.opsForValue().setIfAbsent("kb:document-conflict:nonce:" + caller + ":" + nonce,
                                    "1", Duration.ofSeconds(ttl))));
            ConflictProtocol.PermitCheck check = parse(body);
            var pair = mapper.pairByExecution(check.executionId());
            if (pair == null || pair.getId() == null || pair.getCheckId() == null
                    || pair.getGeneration() == null || pair.getGeneration() != check.generation()) {
                return response(200, false, "SOURCE_CHANGED_DURING_EXECUTION");
            }
            if (pair.getDeadlineAt() == null || !pair.getDeadlineAt().toInstant().isAfter(clock.instant())) {
                return response(200, false, "TIMEOUT");
            }
            preflight.requireCurrentPermit(pair.getCheckId(), pair.getId(), check.executionId(), check.generation());
            if (!pair.getDeadlineAt().toInstant().isAfter(clock.instant())) {
                return response(200, false, "TIMEOUT");
            }
            return response(200, true, null);
        } catch (SecurityException | NumberFormatException denied) {
            return response(403, false, "DEPENDENCY_UNAVAILABLE");
        } catch (ConflictAccessFailure | ConflictPreflightFailure denied) {
            if (denied instanceof ConflictPreflightFailure failed
                    && failed.reason() == ConflictPreflightFailure.Reason.DEPENDENCY_UNAVAILABLE
                    || denied instanceof ConflictAccessFailure access && access.errorCode() == ConflictErrorCode.DEPENDENCY_UNAVAILABLE) {
                return response(503, false, "DEPENDENCY_UNAVAILABLE");
            }
            return response(200, false, "SOURCE_CHANGED_DURING_EXECUTION");
        } catch (IOException malformed) {
            return response(400, false, "DEPENDENCY_UNAVAILABLE");
        } catch (RuntimeException unavailable) {
            return response(503, false, "DEPENDENCY_UNAVAILABLE");
        }
    }

    private ConflictProtocol.PermitCheck parse(byte[] body) throws IOException {
        JsonNode node = JSON.readTree(body);
        Set<String> fields = Set.of("executionId", "generation");
        if (node == null || !node.isObject() || node.size() != fields.size()
                || !fields.stream().allMatch(node::has) || !node.get("executionId").isTextual()
                || !node.get("generation").isIntegralNumber() || !node.get("generation").canConvertToLong()
                || node.get("generation").longValue() <= 0) {
            throw new IOException("许可请求无效");
        }
        String rawId = node.get("executionId").textValue();
        try {
            var id = java.util.UUID.fromString(rawId);
            if (!id.toString().equals(rawId)) {
                throw new IOException("执行标识无效");
            }
            return new ConflictProtocol.PermitCheck(id, node.get("generation").longValue());
        } catch (IllegalArgumentException malformed) {
            throw new IOException("执行标识无效");
        }
    }

    private ResponseEntity<ConflictProtocol.PermitResult> response(int status, boolean permitted, String reason) {
        return ResponseEntity.status(status).cacheControl(CacheControl.noStore())
                .body(new ConflictProtocol.PermitResult(permitted, reason, Instant.now(clock)));
    }
}
