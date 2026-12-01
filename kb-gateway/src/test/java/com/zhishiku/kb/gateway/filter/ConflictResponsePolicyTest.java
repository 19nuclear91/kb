package com.zhishiku.kb.gateway.filter;

import cn.dev33.satoken.stp.StpUtil;
import cn.dev33.satoken.reactor.context.SaReactorSyncHolder;
import com.zhishiku.kb.common.security.AuthenticationCheck;
import com.zhishiku.kb.common.security.AuthenticationEndpoints;
import com.zhishiku.kb.common.security.IdentityException;
import com.zhishiku.kb.gateway.auth.AuthenticationClient;
import com.zhishiku.kb.gateway.auth.CurrentIdentityFilter;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpMethod;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.web.server.MockServerWebExchange;
import reactor.core.publisher.Mono;

import java.util.List;
import java.net.URI;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.when;

class ConflictResponsePolicyTest {
    @Test
    void internalPathsNeverReachDownstreamAndPublicFailuresAreNoStore() {
        var calls = new AtomicInteger();
        var filter = new ConflictResponsePolicy();
        for (String path : List.of("/internal/knowledge-conflicts/run", "/internal/knowledge-conflicts/stop", "/internal/knowledge-conflicts/settle", "/internal/knowledge-conflicts/permit")) {
            var exchange = MockServerWebExchange.from(MockServerHttpRequest.post(path));
            filter.filter(exchange, ignored -> {
                calls.incrementAndGet();
                return Mono.empty();
            }).block();
            assertThat(exchange.getResponse().getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
            assertThat(exchange.getResponse().getHeaders().getCacheControl()).isEqualTo("no-store");
        }
        assertThat(calls).hasValue(0);
        var exchange = MockServerWebExchange.from(MockServerHttpRequest.method(HttpMethod.GET,
                URI.create("/api/knowledge%2Dconflict-checks/51")));
        filter.filter(exchange, current -> {
            current.getResponse().getHeaders().setCacheControl("public");
            current.getResponse().setStatusCode(HttpStatus.SERVICE_UNAVAILABLE);
            return current.getResponse().setComplete();
        }).block();
        assertThat(exchange.getResponse().getHeaders().getCacheControl()).isEqualTo("no-store");
    }

    @Test
    void revokedEpochPasswordChangeAndDisabledIdentityCannotReachConflictRoutes() {
        var client = mock(AuthenticationClient.class);
        var gate = new CurrentIdentityFilter(client);
        try (var holder = mockStatic(SaReactorSyncHolder.class);
             var tokens = mockStatic(StpUtil.class)) {
            tokens.when(StpUtil::getTokenValue).thenReturn("old-token");
            for (String path : List.of("/api/knowledge-conflict-checks", "/api/knowledge-conflict-checks/51/cancel", "/api/knowledge-conflict-checks/51/findings/81/reviews")) {
                assertThat(AuthenticationEndpoints.isPublic("POST", path)).isFalse();
                when(client.check(any())).thenReturn(Mono.error(IdentityException.unauthorized("old epoch")));
                var exchange = MockServerWebExchange.from(MockServerHttpRequest.post(path));
                var calls = new AtomicInteger();
                new ConflictResponsePolicy().filter(exchange, current -> gate.filter(current, ignored -> {
                    calls.incrementAndGet();
                    return Mono.empty();
                })).block();
                assertThat(calls).hasValue(0);
                assertThat(exchange.getResponse().getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
                assertThat(exchange.getResponse().getHeaders().getCacheControl()).isEqualTo("no-store");
                when(client.check(any())).thenReturn(Mono.just(new AuthenticationCheck(41, 8, true)));
                var password = MockServerWebExchange.from(MockServerHttpRequest.post(path));
                gate.filter(password, ignored -> {
                    calls.incrementAndGet();
                    return Mono.empty();
                }).block();
                assertThat(calls).hasValue(0);
                assertThat(password.getResponse().getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
            }
        }
    }
}
