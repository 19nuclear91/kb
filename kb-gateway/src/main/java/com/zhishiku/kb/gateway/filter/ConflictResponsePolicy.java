package com.zhishiku.kb.gateway.filter;

import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;
import org.springframework.web.server.WebFilter;
import org.springframework.web.server.WebFilterChain;
import org.springframework.web.util.UriUtils;
import reactor.core.publisher.Mono;

import java.nio.charset.StandardCharsets;

/** 公开检查无缓存，内部执行协议明确拒绝经浏览器网关进入。 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
public class ConflictResponsePolicy implements WebFilter {
    @Override
    public Mono<Void> filter(ServerWebExchange exchange, WebFilterChain chain) {
        String path = exchange.getRequest().getPath().pathWithinApplication().value();
        try {
            path = UriUtils.decode(path, StandardCharsets.UTF_8);
        } catch (IllegalArgumentException malformed) {
            // 无效地址交给路由拒绝，诊断不记录请求内容。
        }
        boolean internal = path.equals("/internal/knowledge-conflicts") || path.startsWith("/internal/knowledge-conflicts/");
        if (internal || path.equals("/api/knowledge-conflict-checks") || path.startsWith("/api/knowledge-conflict-checks/")) {
            exchange.getResponse().getHeaders().setCacheControl("no-store");
            exchange.getResponse().beforeCommit(() -> {
                exchange.getResponse().getHeaders().setCacheControl("no-store");
                return Mono.empty();
            });
        }
        if (internal) {
            exchange.getResponse().setStatusCode(HttpStatus.NOT_FOUND);
            return exchange.getResponse().setComplete();
        }
        return chain.filter(exchange);
    }
}
