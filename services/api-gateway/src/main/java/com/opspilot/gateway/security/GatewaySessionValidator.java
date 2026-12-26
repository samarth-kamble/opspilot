package com.opspilot.gateway.security;

import com.opspilot.gateway.config.GatewayProperties;
import com.opspilot.gateway.config.GatewayHttpResilience;
import com.opspilot.resilience.HttpResilience.Operation;
import java.time.Duration;
import org.springframework.http.HttpHeaders;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Component;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Mono;

@Component
public class GatewaySessionValidator {
    private final WebClient client;
    private final GatewayProperties properties;
    private final GatewayHttpResilience resilience;
    public GatewaySessionValidator(WebClient client, GatewayProperties properties, GatewayHttpResilience resilience) {
        this.client = client; this.properties = properties; this.resilience = resilience;
    }
    public Mono<Void> validate(Jwt jwt, String correlation) {
        return resilience.call(Operation.IDENTITY_SESSION, permit -> client.post().uri(properties.identityUrl().resolve("/internal/v1/identity/sessions/validate"))
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + jwt.getTokenValue())
                .header("X-OpsPilot-Service-Credential", properties.serviceToken())
                .header("X-Correlation-ID", correlation)
                .exchangeToMono(response -> {
                    int status = response.statusCode().value();
                    return response.releaseBody().thenReturn(status);
                }).timeout(Duration.ofMillis(properties.validationTimeoutMs()))
                .doOnNext(permit::status))
                .flatMap(status -> status == 204 ? Mono.<Void>empty() : Mono.error(new GatewayFailure(
                        status == 401 ? 401 : 503,
                        status == 401 ? "Session authorization is no longer valid." : "Session validation is unavailable.",
                        status == 401 ? 0 : 5)))
                .onErrorMap(e -> !(e instanceof GatewayFailure), e -> new GatewayFailure(503, "Session validation is unavailable.", 5));
    }
}
