package com.zhishiku.kb.ai.controller.conflict;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.zhishiku.kb.ai.config.KnowledgeConflictProperties;
import com.zhishiku.kb.ai.service.impl.conflict.ConflictInference;
import com.zhishiku.kb.common.domain.dto.conflict.ConflictProtocol;
import com.zhishiku.kb.common.domain.dto.conflict.ConflictRequestSignature;
import com.zhishiku.kb.common.enums.conflict.ConflictAnalysisStatus;
import com.zhishiku.kb.common.enums.conflict.ConflictApplicabilityKind;
import com.zhishiku.kb.common.enums.conflict.ConflictSourceRole;
import com.zhishiku.kb.common.enums.conflict.ConflictUsageStatus;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.data.redis.core.ReactiveStringRedisTemplate;
import org.springframework.data.redis.core.ReactiveValueOperations;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import reactor.core.publisher.Mono;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class ConflictInternalControllerTest {
    private final ObjectMapper json = new ObjectMapper().findAndRegisterModules();
    private final Clock clock = Clock.fixed(Instant.parse("2026-12-01T12:00:00Z"), ZoneOffset.UTC);
    private final String secret = "conflict-test-key-with-at-least-32-bytes";
    private final ConflictInference engine = mock(ConflictInference.class);
    private final ReactiveStringRedisTemplate redis = mock(ReactiveStringRedisTemplate.class);
    @SuppressWarnings("unchecked")
    private final ReactiveValueOperations<String, String> values = mock(ReactiveValueOperations.class);
    private ConflictInternalController controller;

    @BeforeEach
    void setup() {
        var beans = new StaticListableBeanFactory();
        beans.addBean("engine", engine);
        var config = new KnowledgeConflictProperties();
        config.setSecret(secret);
        when(redis.opsForValue()).thenReturn(values);
        when(values.setIfAbsent(anyString(), anyString(), any(Duration.class))).thenReturn(Mono.just(true));
        controller = new ConflictInternalController(beans.getBeanProvider(ConflictInference.class), redis, config, clock,
                mock(com.zhishiku.kb.ai.service.conflict.ConflictQuota.class));
    }

    @Test
    void signedCompleteRunDecodesInstantsAndDatesWithoutUserCredentials() throws Exception {
        var source = new ConflictProtocol.Source(ConflictSourceRole.MAIN, 1, 2, 1,
                ConflictApplicabilityKind.DATE, LocalDate.of(2026, 1, 1), LocalDate.of(2026, 12, 31),
                4, 2, "parser", "digest", List.of());
        var run = new ConflictProtocol.Run(UUID.randomUUID(), 129, 3, clock.instant().plusSeconds(60), 12000, 2048, 4 * 1024 * 1024,
                source, source);
        var result = new ConflictProtocol.Outcome(ConflictAnalysisStatus.COMPLETED, null, ConflictUsageStatus.KNOWN,
                10L, 2L, new ConflictProtocol.Result(List.of()));
        when(engine.run(run)).thenReturn(Mono.just(result));
        var response = call("run", json.writeValueAsString(run));
        assertThat(response.getStatusCode().value()).isEqualTo(200);
        assertThat(response.getHeaders().getCacheControl()).isEqualTo("no-store");
        assertThat(response.getBody()).isEqualTo(result);
        verify(engine).run(run);
    }

    @Test
    void malformedOrDuplicateFieldsAreRejectedBeforeExecution() {
        for (String body : List.of("{\"executionId\":null,\"generation\":1}",
                "{\"generation\":1,\"generation\":2}", "{\"generation\":1.5}")) {
            assertThat(call("stop", body).getStatusCode().value()).isEqualTo(400);
        }
        verifyNoInteractions(engine);
    }

    @Test
    void replayedNonceAndOversizedBodyCannotReachExecution() {
        when(values.setIfAbsent(anyString(), anyString(), any(Duration.class))).thenReturn(Mono.just(false));
        assertThat(call("stop", "{}").getStatusCode().value()).isEqualTo(403);
        assertThat(call("stop", "x".repeat(4097)).getStatusCode().value()).isEqualTo(413);
        verifyNoInteractions(engine);
    }

    private ResponseEntity<?> call(String operation, String body) {
        String path = ConflictProtocol.ROOT + operation;
        var signed = ConflictRequestSignature.sign(secret, "kb-app", "POST", path,
                body.getBytes(StandardCharsets.UTF_8), clock);
        var request = MockServerHttpRequest.post(path).header("X-Conflict-Protocol", signed.protocolVersion())
                .header("X-Service-Caller", signed.caller()).header("X-Service-Timestamp", Long.toString(signed.timestamp()))
                .header("X-Service-Nonce", signed.nonce()).header("X-Service-Signature", signed.signature()).body(body);
        return controller.handle(operation, request).block(Duration.ofSeconds(5));
    }
}
