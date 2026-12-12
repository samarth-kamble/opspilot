package com.opspilot.gateway.security;

import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.server.*;
import reactor.core.publisher.Mono;

@Component
@Order(-2)
public class GatewayExceptionHandler implements WebExceptionHandler {
    private final GatewayProblems problems;
    public GatewayExceptionHandler(GatewayProblems problems) { this.problems = problems; }
    @Override public Mono<Void> handle(ServerWebExchange exchange, Throwable error) {
        if (exchange.getResponse().isCommitted()) return Mono.error(error);
        if (error instanceof GatewayFailure failure) return problems.write(exchange, failure.status, failure.getMessage(), failure.retryAfter);
        int status = 500;
        for (Throwable cause = error; cause != null; cause = cause.getCause()) {
            if (cause instanceof java.util.concurrent.TimeoutException || cause instanceof io.netty.handler.timeout.ReadTimeoutException) { status = 504; break; }
            if (cause instanceof java.io.IOException) status = 502;
            if (cause instanceof ResponseStatusException response) status = response.getStatusCode().value();
        }
        return problems.write(exchange, status, status == 504 ? "Upstream response timed out." : status == 502 ? "Identity Service is unavailable." : "Gateway request failed.", status == 503 ? 5 : 0);
    }
}
