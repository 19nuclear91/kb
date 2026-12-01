package com.zhishiku.kb.app.controller.conflict;

import com.zhishiku.kb.app.domain.conflict.ConflictPairEntity;
import com.zhishiku.kb.app.mapper.conflict.KnowledgeConflictMapper;
import com.zhishiku.kb.app.service.impl.conflict.ConflictPreflightFailure;
import com.zhishiku.kb.app.service.impl.conflict.ConflictPreflightService;
import com.zhishiku.kb.common.domain.dto.conflict.ConflictRequestSignature;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.mock.web.MockHttpServletRequest;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ConflictInternalControllerTest {
    private final String secret = "conflict-test-key-with-at-least-32-bytes";
    private final Clock clock = Clock.fixed(Instant.parse("2026-12-01T12:00:00Z"), ZoneOffset.UTC);
    private final ConflictPreflightService preflight = mock(ConflictPreflightService.class);
    private final KnowledgeConflictMapper mapper = mock(KnowledgeConflictMapper.class);
    private final StringRedisTemplate redis = mock(StringRedisTemplate.class);
    @SuppressWarnings("unchecked")
    private final ValueOperations<String, String> values = mock(ValueOperations.class);
    private final ConflictInternalController controller = new ConflictInternalController(preflight, mapper, redis,
            secret, 30, 90, clock);
    private final UUID execution = UUID.randomUUID();
    private final ConflictPairEntity pair = new ConflictPairEntity();

    @BeforeEach
    void setup() {
        when(redis.opsForValue()).thenReturn(values);
        when(values.setIfAbsent(anyString(), anyString(), any(Duration.class))).thenReturn(true);
        pair.setId(73L);
        pair.setCheckId(51L);
        pair.setGeneration(129L);
        pair.setDeadlineAt(OffsetDateTime.ofInstant(clock.instant().plusSeconds(60), ZoneOffset.UTC));
        when(mapper.pairByExecution(execution)).thenReturn(pair);
    }

    @Test
    void signatureAndCurrentExecutionPermitAreRequiredWithoutUserToken() {
        var response = controller.permit("permit", request(129));
        assertThat(response.getStatusCode().value()).isEqualTo(200);
        assertThat(response.getBody().permitted()).isTrue();
        assertThat(response.getHeaders().getCacheControl()).isEqualTo("no-store");
        verify(preflight).requireCurrentPermit(51, 73, execution, 129);
        assertThat(controller.permit("permit", request(128)).getBody().permitted()).isFalse();
        verify(preflight, never()).requireCurrentPermit(51, 73, execution, 128);
    }

    @Test
    void dependencyFailureRemainsUnavailableAndDeadlineRemainsTimeout() {
        doThrow(new ConflictPreflightFailure(ConflictPreflightFailure.Reason.DEPENDENCY_UNAVAILABLE))
                .when(preflight).requireCurrentPermit(51, 73, execution, 129);
        var response = controller.permit("permit", request(129));
        assertThat(response.getStatusCode().value()).isEqualTo(503);
        assertThat(response.getBody().safeReason()).isEqualTo("DEPENDENCY_UNAVAILABLE");
        pair.setDeadlineAt(OffsetDateTime.ofInstant(clock.instant(), ZoneOffset.UTC));
        assertThat(controller.permit("permit", request(129)).getBody().safeReason()).isEqualTo("TIMEOUT");
    }

    private MockHttpServletRequest request(long generation) {
        String path = "/internal/knowledge-conflicts/permit";
        byte[] body = ("{\"executionId\":\"" + execution + "\",\"generation\":" + generation + "}")
                .getBytes(StandardCharsets.UTF_8);
        var signed = ConflictRequestSignature.sign(secret, "kb-ai", "POST", path, body, clock);
        var request = new MockHttpServletRequest("POST", path);
        request.setContent(body);
        request.addHeader("X-Conflict-Protocol", signed.protocolVersion());
        request.addHeader("X-Service-Caller", signed.caller());
        request.addHeader("X-Service-Timestamp", Long.toString(signed.timestamp()));
        request.addHeader("X-Service-Nonce", signed.nonce());
        request.addHeader("X-Service-Signature", signed.signature());
        return request;
    }
}
