package com.opspilot.incident.security;

import com.opspilot.resilience.HttpResilience;
import com.opspilot.resilience.HttpResilience.Operation;

import java.util.UUID;

import com.opspilot.incident.config.IdentityAuthorizationProperties;
import com.opspilot.incident.exception.IncidentProblems.Rejected;
import org.springframework.http.HttpStatus;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

@Component
public class AssigneeValidator {
    private final IdentityAuthorizationProperties properties;
    private final RestClient identity;

    public AssigneeValidator(IdentityAuthorizationProperties properties, JdkClientHttpRequestFactory factory, HttpResilience resilience) {
        this.properties = properties;
        identity = RestClient.builder().requestFactory(factory)
                .requestInterceptor(resilience.boundary(Operation.IDENTITY_ASSIGNEE).interceptor()).build();
    }

    public void requireEligible(Jwt caller, UUID userId) {
        int status;
        try {
            status = identity.post().uri(properties.baseUrl().resolve(
                            "/internal/v1/identity/incident-assignees/validate?userId=" + userId))
                    .headers(headers -> headers.setBearerAuth(caller.getTokenValue()))
                    .header("X-OpsPilot-Service-Credential", properties.serviceToken())
                    .exchange((request, response) -> response.getStatusCode().value());
        } catch (RestClientException unavailable) {
            status = 503;
        }
        switch (status) {
            case 204 -> { }
            case 401 -> throw new Rejected(HttpStatus.UNAUTHORIZED, "Session is no longer active.");
            case 422 -> throw new Rejected(HttpStatus.BAD_REQUEST, "Assignee is not eligible in this workspace.");
            default -> throw new Rejected(HttpStatus.SERVICE_UNAVAILABLE, "Assignment validation is unavailable.");
        }
    }
}
