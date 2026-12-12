package com.opspilot.gateway.security;

import com.opspilot.gateway.config.GatewayProperties;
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
    public GatewaySessionValidator(WebClient client, GatewayProperties properties) {
        this.client = client; this.properties = properties;
    }
    public Mono<Void> validate(Jwt jwt, String correlation) {
        return client.post().uri(properties.identityUrl().resolve("/internal/v1/identity/sessions/validate"))
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + jwt.getTokenValue())
                .header("X-OpsPilot-Service-Credential", properties.serviceToken())
                .header("X-Correlation-ID", correlation)
                .exchangeToMono(response -> {
                    int status = response.statusCode().value();
                    return response.releaseBody().then(status == 204 ? Mono.<Void>empty()
                            : Mono.error(new GatewayFailure(status == 401 ? 401 : 503,
                                    status == 401 ? "Session authorization is no longer valid." : "Session validation is unavailable.",
                                    status == 401 ? 0 : 5)));
                }).timeout(Duration.ofMillis(properties.validationTimeoutMs()))
                .onErrorMap(e -> !(e instanceof GatewayFailure), e -> new GatewayFailure(503, "Session validation is unavailable.", 5));
    }
}
