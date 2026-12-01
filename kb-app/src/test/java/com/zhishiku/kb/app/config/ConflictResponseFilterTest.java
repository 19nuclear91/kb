package com.zhishiku.kb.app.config;

import com.zhishiku.kb.app.controller.conflict.ConflictAdmissionController;
import jakarta.servlet.DispatcherType;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletResponse;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import java.io.IOException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;

class ConflictResponseFilterTest {
    private final ConflictResponseFilter filter = new ConflictResponseFilter();

    @Test
    void allAdmissionResponsesAreNoStoreEvenWhenDownstreamAttemptsToEnableCaching() throws Exception {
        var request = request(ConflictAdmissionController.PATH, "GET");
        var response = new MockHttpServletResponse();
        FilterChain chain = (ignoredRequest, downstream) -> ((HttpServletResponse) downstream)
                .setHeader("Cache-Control", "public, max-age=600");

        filter.doFilter(request, response, chain);

        assertThat(response.getHeader("Cache-Control")).isEqualTo("no-store");
    }

    @Test
    void oversizedCreateIsRejectedBeforeAuthenticationAndMarkedNoStore() throws Exception {
        var request = request(ConflictAdmissionController.PATH, "POST");
        request.setContent(new byte[ConflictAdmissionController.CREATE_BODY_LIMIT_BYTES + 1]);
        var response = new MockHttpServletResponse();
        FilterChain chain = mock(FilterChain.class);

        filter.doFilter(request, response, chain);

        assertThat(response.getStatus()).isEqualTo(413);
        assertThat(response.getHeader("Cache-Control")).isEqualTo("no-store");
        assertThat(response.getContentAsString()).contains("VALIDATION_FAILED").doesNotContain("private");
        verifyNoInteractions(chain);
    }

    @Test
    void errorDispatchForOriginalAdmissionPathRemainsNoStore() throws IOException, ServletException {
        var request = request("/error", "GET");
        request.setDispatcherType(DispatcherType.ERROR);
        request.setAttribute(jakarta.servlet.RequestDispatcher.ERROR_REQUEST_URI, ConflictAdmissionController.PATH);
        var response = new MockHttpServletResponse();
        FilterChain chain = (ignoredRequest, downstream) -> ((HttpServletResponse) downstream)
                .setHeader("Cache-Control", "no-cache");

        filter.doFilter(request, response, chain);

        assertThat(response.getHeader("Cache-Control")).isEqualTo("no-store");
    }

    private static MockHttpServletRequest request(String path, String method) {
        var request = new MockHttpServletRequest(method, path);
        request.setRequestURI(path);
        return request;
    }
}
