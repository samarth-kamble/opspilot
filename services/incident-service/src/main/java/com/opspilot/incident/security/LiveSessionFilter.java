package com.opspilot.incident.security;

import java.io.IOException;

import com.opspilot.incident.config.IdentityAuthorizationProperties;
import com.opspilot.incident.exception.IncidentProblems;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.filter.OncePerRequestFilter;
import tools.jackson.databind.ObjectMapper;

final class LiveSessionFilter extends OncePerRequestFilter {
    private final RestClient identity;
    private final IdentityAuthorizationProperties properties;
    private final ObjectMapper json;

    LiveSessionFilter(RestClient identity, IdentityAuthorizationProperties properties, ObjectMapper json) {
        this.identity = identity;
        this.properties = properties;
        this.json = json;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        if (!(SecurityContextHolder.getContext().getAuthentication() instanceof JwtAuthenticationToken auth)) {
            chain.doFilter(request, response);
            return;
        }

        int status;
        try {
            status = identity.post().uri(properties.baseUrl().resolve("/internal/v1/identity/sessions/validate"))
                    .headers(headers -> headers.setBearerAuth(auth.getToken().getTokenValue()))
                    .header("X-OpsPilot-Service-Credential", properties.serviceToken())
                    .exchange((ignored, result) -> result.getStatusCode().value());
        } catch (RestClientException unavailable) {
            status = 503;
        }
        if (status == 401) {
            IncidentProblems.write(response, json, HttpStatus.UNAUTHORIZED, "Access token session is no longer active.");
        } else if (status != 204) {
            IncidentProblems.write(response, json, HttpStatus.SERVICE_UNAVAILABLE, "Session validation is unavailable.");
        } else if (auth.getToken().getClaimAsString("org_id") == null) {
            IncidentProblems.write(response, json, HttpStatus.FORBIDDEN, "Select a workspace to manage incidents.");
        } else {
            chain.doFilter(request, response);
        }
    }
}
