package com.opspilot.monitoring.operations;

import java.io.IOException;
import java.util.Collections;

import com.opspilot.resilience.CorrelationIds;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
class RequestCorrelationFilter extends OncePerRequestFilter {
    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws IOException, ServletException {
        String id = CorrelationIds.resolve(Collections.list(request.getHeaders(CorrelationIds.HEADER)));
        response.setHeader(CorrelationIds.HEADER, id);
        try (var ignored = CorrelationIds.bind(id)) {
            chain.doFilter(request, response);
        }
    }
}
