package com.opspilot.gateway.config;

import com.opspilot.resilience.HttpResilience.Operation;
import com.opspilot.resilience.CorrelationIds;
import org.springframework.web.reactive.function.client.ClientRequest;
import org.springframework.core.io.buffer.DefaultDataBufferFactory;
import org.springframework.web.client.ResourceAccessException;

import com.opspilot.gateway.security.*;
import java.time.Duration;
import java.net.URI;
import java.util.*;
import io.netty.channel.ChannelOption;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.*;
import org.springframework.core.env.Environment;
import org.springframework.cloud.gateway.config.HttpClientCustomizer;
import org.springframework.cloud.gateway.route.RouteLocator;
import org.springframework.cloud.gateway.route.builder.RouteLocatorBuilder;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpHeaders;
import org.springframework.security.config.web.server.*;
import org.springframework.security.oauth2.core.*;
import org.springframework.security.oauth2.jose.jws.SignatureAlgorithm;
import org.springframework.security.oauth2.jwt.*;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.security.oauth2.server.resource.web.server.authentication.ServerBearerTokenAuthenticationConverter;
import org.springframework.security.web.server.*;
import org.springframework.security.web.server.context.NoOpServerSecurityContextRepository;
import org.springframework.security.web.server.util.matcher.ServerWebExchangeMatcher;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.reactive.UrlBasedCorsConfigurationSource;
import org.springframework.web.reactive.function.client.WebClient;
import org.springframework.http.client.reactive.ReactorClientHttpConnector;
import reactor.netty.http.client.HttpClient;
import reactor.core.publisher.Mono;

@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(GatewayProperties.class)
public class GatewayConfiguration {
    @Bean
    WebClient identityClient(GatewayProperties p, Environment environment) {
        boolean local = environment.matchesProfiles("local-dev");
        for (URI uri : List.of(p.identityUrl(), p.jwksUrl(), p.monitoringUrl(), p.incidentUrl())) {
            boolean loopback = Set.of("localhost", "127.0.0.1", "::1", "[::1]").contains(uri.getHost());
            if (!uri.getScheme().equals("https") && !(local && loopback))
                throw new IllegalArgumentException("Gateway upstreams require HTTPS; local-dev permits loopback HTTP only.");
        }
        HttpClient http = HttpClient.create().disableRetry(true).followRedirect(false)
                .option(ChannelOption.CONNECT_TIMEOUT_MILLIS, p.connectTimeoutMs())
                .responseTimeout(Duration.ofMillis(p.validationTimeoutMs()));
        return WebClient.builder().clientConnector(new ReactorClientHttpConnector(http))
                .codecs(c -> c.defaultCodecs().maxInMemorySize(16384)).build();
    }

    @Bean
    HttpClientCustomizer disableTransportRetries() {
        return client -> client.disableRetry(true).followRedirect(false);
    }

    @Bean
    RouteLocator publicRouteLocator(RouteLocatorBuilder builder, GatewayRoutes routes, GatewayProperties p) {
        return builder.routes().route("identity-public-contracts", r -> r.predicate(exchange ->
                routes.find(exchange.getRequest().getMethod(), exchange.getRequest().getPath().value())
                        .filter(route -> route.target() == GatewayRoutes.Target.IDENTITY).isPresent())
                .filters(f -> f.dedupeResponseHeader("Access-Control-Allow-Origin Access-Control-Allow-Credentials", "RETAIN_FIRST")
                        .filter((exchange, chain) -> chain.filter(exchange.mutate().request(exchange.getRequest().mutate()
                                .headers(h -> {
                                    h.set("X-OpsPilot-Service-Credential", p.serviceToken());
                                    h.set("X-OpsPilot-Client-IP", GatewayIngressFilter.clientIp(exchange));
                                }).build()).build())))
                .uri(p.identityUrl().toString()))
                .route("monitoring-public-contracts", r -> r.predicate(exchange ->
                        routes.find(exchange.getRequest().getMethod(), exchange.getRequest().getPath().value())
                                .filter(route -> route.target() == GatewayRoutes.Target.MONITORING).isPresent())
                        .filters(f -> f.filter((exchange, chain) -> chain.filter(exchange.mutate()
                                .request(exchange.getRequest().mutate().headers(headers -> {
                                    headers.remove(HttpHeaders.COOKIE);
                                    headers.remove("X-OpsPilot-CSRF");
                                }).build()).build())))
                        .uri(p.monitoringUrl().toString()))
                .route("incident-public-contracts", r -> r.predicate(exchange ->
                        routes.find(exchange.getRequest().getMethod(), exchange.getRequest().getPath().value())
                                .filter(route -> route.target() == GatewayRoutes.Target.INCIDENT).isPresent())
                        .filters(f -> f.removeRequestHeader(HttpHeaders.COOKIE).removeRequestHeader("X-OpsPilot-CSRF"))
                        .uri(p.incidentUrl().toString()))
                .build();
    }

    @Bean
    ReactiveJwtDecoder jwtDecoder(GatewayProperties p, WebClient client, GatewayHttpResilience resilience) {
        var jwks = client.mutate().filter((request, next) -> Mono.deferContextual(context -> {
            String id = context.getOrDefault(CorrelationIds.HEADER, CorrelationIds.resolve(List.of()));
            var correlated = ClientRequest.from(request).header(CorrelationIds.HEADER, id).build();
            return resilience.call(Operation.IDENTITY_JWKS, permit ->
                next.exchange(correlated).flatMap(response -> response.bodyToMono(byte[].class)
                        .defaultIfEmpty(new byte[0]).map(bytes -> {
                            permit.status(response.statusCode().value());
                            return response.mutate().body(reactor.core.publisher.Flux.just(
                                    DefaultDataBufferFactory.sharedInstance.wrap(bytes))).build();
                        })).timeout(Duration.ofMillis(p.validationTimeoutMs())));
        })).build();
        var decoder = NimbusReactiveJwtDecoder.withJwkSetUri(p.jwksUrl().toString())
                .jwsAlgorithm(SignatureAlgorithm.RS256).webClient(jwks).build();
        OAuth2TokenValidator<Jwt> claims = jwt -> {
            try {
                for (String key : List.of("sub", "sid", "jti")) UUID.fromString(jwt.getClaimAsString(key));
                if (!jwt.getAudience().contains(p.audience()) || jwt.getIssuedAt() == null || jwt.getExpiresAt() == null
                        || !jwt.getExpiresAt().isAfter(jwt.getIssuedAt())
                        || jwt.getIssuedAt().isAfter(java.time.Instant.now().plusSeconds(30))) throw new IllegalArgumentException();
                String org = jwt.getClaimAsString("org_id"), role = jwt.getClaimAsString("role");
                if ((org == null) != (role == null)) throw new IllegalArgumentException();
                if (org != null) {
                    UUID.fromString(org);
                    if (!Set.of("OWNER", "ADMIN", "ENGINEER", "VIEWER").contains(role)) throw new IllegalArgumentException();
                }
                return OAuth2TokenValidatorResult.success();
            } catch (RuntimeException invalid) {
                return OAuth2TokenValidatorResult.failure(new OAuth2Error("invalid_token", "Required JWT claims are invalid.", null));
            }
        };
        decoder.setJwtValidator(new DelegatingOAuth2TokenValidator<>(new JwtTimestampValidator(Duration.ofSeconds(30)),
                new JwtIssuerValidator(p.issuer()), claims));
        return decoder;
    }

    @Bean
    SecurityWebFilterChain security(ServerHttpSecurity http, GatewayProperties p, GatewayRoutes routes,
            GatewayProblems problems, GatewayRateLimiter limiter, GatewaySessionValidator sessions) {
        var cors = new CorsConfiguration();
        cors.setAllowedOrigins(p.allowedOrigins()); cors.setAllowCredentials(true);
        cors.setAllowedMethods(List.of("GET", "POST", "PUT", "PATCH", "DELETE", "OPTIONS"));
        cors.setAllowedHeaders(List.of("Authorization", "Content-Type", "X-OpsPilot-CSRF", "X-Correlation-ID"));
        cors.setExposedHeaders(List.of("Retry-After", "X-Correlation-ID")); cors.setMaxAge(600L);
        var source = new UrlBasedCorsConfigurationSource();
        var locationCors = new CorsConfiguration(cors);
        locationCors.addExposedHeader(HttpHeaders.LOCATION);
        source.registerCorsConfiguration("/api/v1/services/**", locationCors);
        source.registerCorsConfiguration("/api/v1/incidents/**", locationCors);
        source.registerCorsConfiguration("/**", cors);
        ServerWebExchangeMatcher permitted = exchange -> routes.find(exchange.getRequest().getMethod(),
                exchange.getRequest().getPath().value()).filter(r -> r.access() != GatewayRoutes.Access.PROTECTED)
                .isPresent() ? ServerWebExchangeMatcher.MatchResult.match() : ServerWebExchangeMatcher.MatchResult.notMatch();
        var bearer = new ServerBearerTokenAuthenticationConverter();
        return http
                // Stateless Bearer endpoints do not use ambient cookies. Cookie mutations are
                // protected by mandatory exact Origin + JSON + custom header in GatewayIngressFilter.
                .csrf(ServerHttpSecurity.CsrfSpec::disable)
                .cors(c -> c.configurationSource(source))
                .formLogin(ServerHttpSecurity.FormLoginSpec::disable).httpBasic(ServerHttpSecurity.HttpBasicSpec::disable)
                .logout(ServerHttpSecurity.LogoutSpec::disable).requestCache(ServerHttpSecurity.RequestCacheSpec::disable)
                .securityContextRepository(NoOpServerSecurityContextRepository.getInstance())
                .authorizeExchange(a -> a.matchers(permitted).permitAll().anyExchange().authenticated())
                .oauth2ResourceServer(o -> o.bearerTokenConverter(exchange -> {
                    boolean skipUserBearer = routes.find(exchange.getRequest().getMethod(), exchange.getRequest().getPath().value())
                            .map(r -> r.access() == GatewayRoutes.Access.COOKIE || r.access() == GatewayRoutes.Access.WEBHOOK).orElse(false);
                    return skipUserBearer ? Mono.empty() : bearer.convert(exchange);
                }).jwt(j -> {}).authenticationEntryPoint((exchange, failure) -> {
                    boolean unavailable = false;
                    for (Throwable cause = failure; cause != null; cause = cause.getCause())
                        if (cause instanceof ResourceAccessException
                                || cause instanceof org.springframework.web.reactive.function.client.WebClientRequestException
                                || cause instanceof java.util.concurrent.TimeoutException
                                || cause instanceof org.springframework.web.reactive.function.client.WebClientResponseException response && response.getStatusCode().is5xxServerError()) unavailable = true;
                    return problems.write(exchange, unavailable ? 503 : 401, unavailable ? "JWT validation is unavailable." : "A valid access token is required.", unavailable ? 5 : 0);
                }))
                .exceptionHandling(e -> e.authenticationEntryPoint((exchange, failure) -> problems.write(exchange, 401, "A valid access token is required.", 0))
                        .accessDeniedHandler((exchange, failure) -> problems.write(exchange, 403, "Access is denied.", 0)))
                .addFilterBefore((exchange, chain) -> exchange.getPrincipal().ofType(JwtAuthenticationToken.class)
                        .flatMap(auth -> {
                            Mono<Void> check = limiter.check("user", auth.getToken().getSubject(), p.userLimit());
                            var route = routes.find(exchange.getRequest().getMethod(), exchange.getRequest().getPath().value())
                                    .orElseThrow();
                            if (route.oauthInitiation())
                                check = check.then(limiter.check("oauth", GatewayIngressFilter.clientIp(exchange), p.oauthLimit()));
                            return check.then(sessions.validate(auth.getToken(), exchange.getAttribute(GatewayProblems.CORRELATION)))
                                    .then(Mono.defer(() -> (route.target() == GatewayRoutes.Target.MONITORING
                                            || route.target() == GatewayRoutes.Target.INCIDENT)
                                            && auth.getToken().getClaimAsString("org_id") == null
                                            ? problems.write(exchange, 403, "Select a workspace to access this resource.", 0).thenReturn(false)
                                            : Mono.just(true)));
                        }).defaultIfEmpty(true).flatMap(allowed -> allowed ? chain.filter(exchange) : Mono.empty()),
                        SecurityWebFiltersOrder.AUTHORIZATION)
                .build();
    }
}
