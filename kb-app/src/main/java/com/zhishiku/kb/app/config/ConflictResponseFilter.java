package com.zhishiku.kb.app.config;

import com.zhishiku.kb.app.controller.conflict.ConflictAdmissionController;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;

/** 在鉴权和参数解析前为冲突检查路径设置禁止缓存。 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
public class ConflictResponseFilter extends OncePerRequestFilter {
    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        String path = PrivateApiResponse.path(request);
        String root = ConflictAdmissionController.PATH;
        return !root.equals(path) && !path.startsWith(root + "/");
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        var protectedResponse = PrivateApiResponse.wrap(response);
        if ("POST".equalsIgnoreCase(request.getMethod())
                && ConflictAdmissionController.PATH.equals(PrivateApiResponse.path(request))
                && request.getContentLengthLong() > ConflictAdmissionController.CREATE_BODY_LIMIT_BYTES) {
            protectedResponse.setStatus(413);
            protectedResponse.setContentType("application/json;charset=UTF-8");
            protectedResponse.getWriter().write("{\"code\":500,\"message\":\"冲突检查请求无法完成\","
                    + "\"data\":{\"errorCode\":\"VALIDATION_FAILED\"}}");
            return;
        }
        try {
            chain.doFilter(request, protectedResponse);
        } finally {
            response.setHeader("Cache-Control", "no-store");
        }
    }

    @Override
    protected boolean shouldNotFilterErrorDispatch() {
        return false;
    }

    @Override
    protected boolean shouldNotFilterAsyncDispatch() {
        return false;
    }

    @Override
    protected void doFilterNestedErrorDispatch(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        doFilterInternal(request, response, chain);
    }
}
