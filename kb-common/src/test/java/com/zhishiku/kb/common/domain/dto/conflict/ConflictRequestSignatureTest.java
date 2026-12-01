package com.zhishiku.kb.common.domain.dto.conflict;

import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.HashSet;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ConflictRequestSignatureTest {
    private final String secret = "0123456789abcdef0123456789abcdef";
    private final Clock clock = Clock.fixed(Instant.parse("2026-11-30T00:00:00Z"), ZoneOffset.UTC);
    private final String path = ConflictProtocol.ROOT + "run";
    private final byte[] body = "{\"executionId\":\"合成数据\"}".getBytes(StandardCharsets.UTF_8);

    @Test
    void acceptsSignedRequestOnceAndRejectsReplay() {
        var seen = new HashSet<String>();
        var nonces = (ConflictRequestSignature.NonceStore)
                (caller, nonce, ttl) -> seen.add(caller + ":" + nonce);
        var headers = ConflictRequestSignature.sign(secret, "kb-app", "POST", path, body, clock);

        assertThatCode(() -> verify(headers, body, path, clock, nonces)).doesNotThrowAnyException();
        assertThatThrownBy(() -> verify(headers, body, path, clock, nonces))
                .isInstanceOf(SecurityException.class).hasMessage("冲突检查内部请求身份无效");
    }

    @Test
    void bindsVersionCallerMethodPathAndRawBody() {
        var headers = ConflictRequestSignature.sign(secret, "kb-app", "POST", path, body, clock);
        var freshNonceStore = (ConflictRequestSignature.NonceStore) (caller, nonce, ttl) -> true;

        assertThatThrownBy(() -> verify(headers, body, path, clock, freshNonceStore, "kb-ai"))
                .isInstanceOf(SecurityException.class);
        assertThatThrownBy(() -> verify(headers, body, ConflictProtocol.ROOT + "stop", clock, freshNonceStore))
                .isInstanceOf(SecurityException.class);
        assertThatThrownBy(() -> verify(headers, new byte[0], path, clock, freshNonceStore))
                .isInstanceOf(SecurityException.class);
        var wrongVersion = new ConflictRequestSignature.Headers("kb-document-conflict-v2", headers.caller(),
                headers.timestamp(), headers.nonce(), headers.signature());
        assertThatThrownBy(() -> verify(wrongVersion, body, path, clock, freshNonceStore))
                .isInstanceOf(SecurityException.class);
        assertThatThrownBy(() -> verify(headers, body, path, Clock.offset(clock, Duration.ofSeconds(31)),
                freshNonceStore)).isInstanceOf(SecurityException.class);
    }

    @Test
    void rejectsWeakKeysAndNonceStoreFailuresWithoutLeakingDetails() {
        assertThatThrownBy(() -> ConflictRequestSignature.sign("short", "kb-app", "POST", path, body, clock))
                .isInstanceOf(SecurityException.class).hasMessage("冲突检查内部请求身份无效").hasNoCause();
        var headers = ConflictRequestSignature.sign(secret, "kb-app", "POST", path, body, clock);
        assertThatThrownBy(() -> verify(headers, body, path, clock, (caller, nonce, ttl) -> {
            throw new IllegalStateException("redis detail");
        })).isInstanceOf(SecurityException.class).hasMessage("冲突检查内部请求身份无效").hasNoCause();
    }

    private void verify(ConflictRequestSignature.Headers headers, byte[] signedBody, String signedPath,
                        Clock now, ConflictRequestSignature.NonceStore nonces) {
        verify(headers, signedBody, signedPath, now, nonces, "kb-app");
    }

    private void verify(ConflictRequestSignature.Headers headers, byte[] signedBody, String signedPath,
                        Clock now, ConflictRequestSignature.NonceStore nonces, String caller) {
        ConflictRequestSignature.verify(secret, caller, "POST", signedPath, signedBody, headers, now, 30, 90,
                nonces);
    }
}
