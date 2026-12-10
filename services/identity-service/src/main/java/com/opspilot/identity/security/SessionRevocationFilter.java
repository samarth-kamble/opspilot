package com.opspilot.identity.security;

import java.io.IOException;
import java.util.UUID;
import com.opspilot.identity.session.service.SessionLifecycleService;
import jakarta.servlet.*;
import jakarta.servlet.http.*;
import org.springframework.dao.DataAccessException;
import org.springframework.http.*;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.filter.OncePerRequestFilter;
import tools.jackson.databind.ObjectMapper;

public class SessionRevocationFilter extends OncePerRequestFilter {
    private final SessionLifecycleService sessions;
    private final ObjectMapper json;
    public SessionRevocationFilter(SessionLifecycleService sessions, ObjectMapper json) {
        this.sessions = sessions;
        this.json = json;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        if (SecurityContextHolder.getContext().getAuthentication() instanceof JwtAuthenticationToken auth) {
            try {
                if (!sessions.acceptsContext(UUID.fromString(auth.getToken().getSubject()),
                        UUID.fromString(auth.getToken().getClaimAsString("sid")),
                        auth.getToken().getClaimAsString("org_id"), auth.getToken().getClaimAsString("role"))) {
                    reject(response, 401, "Access token session is no longer active.");
                    return;
                }
            } catch (DataAccessException unavailable) {
                reject(response, 503, "Authentication is temporarily unavailable.");
                return;
            }
        }
        chain.doFilter(request, response);
    }
    private void reject(HttpServletResponse response, int status, String message) throws IOException {
        response.setStatus(status);
        if (status == 401) response.setHeader("WWW-Authenticate", "Bearer");
        response.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
        json.writeValue(response.getOutputStream(), ProblemDetail.forStatusAndDetail(HttpStatus.valueOf(status), message));
    }
}
