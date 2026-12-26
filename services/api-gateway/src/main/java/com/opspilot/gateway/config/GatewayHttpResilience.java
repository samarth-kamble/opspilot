package com.opspilot.gateway.config;

import java.time.Duration;
import java.util.function.Function;

import com.opspilot.gateway.security.GatewayFailure;
import com.opspilot.resilience.HttpResilience;
import com.opspilot.resilience.HttpResilience.Boundary;
import com.opspilot.resilience.HttpResilience.Operation;
import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.cloud.gateway.filter.GatewayFilterChain;
import org.springframework.cloud.gateway.filter.GlobalFilter;
import org.springframework.cloud.gateway.route.Route;
import org.springframework.core.Ordered;
import org.springframework.core.env.Environment;
import org.springframework.http.HttpStatusCode;
import org.springframework.stereotype.Component;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

import static org.springframework.cloud.gateway.support.ServerWebExchangeUtils.GATEWAY_ROUTE_ATTR;

@Component
public class GatewayHttpResilience implements GlobalFilter, Ordered {
    private final HttpResilience resilience;
    private final Duration deadline;

    public GatewayHttpResilience(Environment environment, MeterRegistry metrics, GatewayProperties properties) {
        this.resilience = new HttpResilience(environment, metrics);
        deadline = Duration.ofMillis(properties.responseTimeoutMs());
    }

    @Override
    public int getOrder() {
        // Wrap the response writer as well as upstream header acquisition.
        return -2;
    }

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, GatewayFilterChain chain) {
        Route route = exchange.getRequiredAttribute(GATEWAY_ROUTE_ATTR);
        Operation operation = switch (route.getId()) {
            case "identity-public-contracts" -> Operation.IDENTITY_ROUTE;
            case "monitoring-public-contracts" -> Operation.MONITORING_ROUTE;
            case "incident-public-contracts" -> Operation.INCIDENT_ROUTE;
            default -> null;
        };
        if (operation == null) return chain.filter(exchange);
        return call(operation, permit -> chain.filter(exchange).timeout(deadline)
                .doOnSuccess(ignored -> {
                    HttpStatusCode status = exchange.getResponse().getStatusCode();
                    permit.status(status == null ? 200 : status.value());
                }))
                .onErrorMap(ResourceAccessException.class,
                        failure -> new GatewayFailure(503, "Upstream service is unavailable.", 5));
    }

    public <T> Mono<T> call(Operation operation, Function<Boundary.Permit, Mono<T>> work) {
        var boundary = resilience.boundary(operation);
        return Mono.using(boundary::acquire, permit -> Mono.defer(() -> work.apply(permit))
                .doOnError(failure -> {
                    if (failure instanceof ResponseStatusException response) {
                        permit.status(response.getStatusCode().value());
                    } else {
                        permit.failure(failure);
                    }
                }), Boundary.Permit::close);
    }
}
