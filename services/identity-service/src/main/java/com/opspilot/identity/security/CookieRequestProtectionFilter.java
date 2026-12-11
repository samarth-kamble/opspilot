package com.opspilot.identity.security;

import java.io.IOException;
import java.util.Collections;
import com.opspilot.identity.config.SessionSecurityProperties;
import jakarta.servlet.*;
import jakarta.servlet.http.*;
import org.springframework.http.*;
import org.springframework.web.filter.OncePerRequestFilter;
import tools.jackson.databind.ObjectMapper;

public class CookieRequestProtectionFilter extends OncePerRequestFilter {
    private final SessionSecurityProperties properties;
    private final ObjectMapper json;

    public CookieRequestProtectionFilter(SessionSecurityProperties properties, ObjectMapper json) {
        this.properties = properties;
        this.json = json;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        boolean cookieOperation = request.getMethod().equals("POST") &&
                (request.getServletPath().equals("/api/v1/auth/refresh") || request.getServletPath().equals("/api/v1/auth/logout"));
        cookieOperation = cookieOperation || ((request.getMethod().equals("POST") || request.getMethod().equals("DELETE"))
                && request.getServletPath().startsWith("/api/v1/auth/oauth/"));
        if (cookieOperation) {
            boolean validJson;
            try {
                validJson = request.getContentType() != null && MediaType.APPLICATION_JSON
                        .isCompatibleWith(MediaType.parseMediaType(request.getContentType()));
            } catch (IllegalArgumentException invalidType) { validJson = false; }
            if (Collections.list(request.getHeaders("Origin")).size() != 1
                    || !properties.allowedOrigins().contains(request.getHeader("Origin"))
                    || !"1".equals(request.getHeader("X-OpsPilot-CSRF")) || !validJson
                    || "cross-site".equals(request.getHeader("Sec-Fetch-Site"))) {
                response.setStatus(403);
                response.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
                json.writeValue(response.getOutputStream(), ProblemDetail.forStatusAndDetail(
                        HttpStatus.FORBIDDEN, "Cookie request origin or CSRF protection failed."));
                return;
            }
        }
        chain.doFilter(request, response);
    }
}
