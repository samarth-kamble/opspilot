package com.opspilot.monitoring.security;

import com.opspilot.resilience.HttpResilience;
import com.opspilot.resilience.HttpResilience.Operation;
import io.micrometer.core.instrument.MeterRegistry;

import java.net.http.HttpClient;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import com.opspilot.monitoring.config.IdentityAuthorizationProperties;
import com.opspilot.monitoring.exception.MonitoringProblems;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.security.authentication.AuthenticationServiceException;
import org.springframework.security.config.ObjectPostProcessor;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.core.OAuth2TokenValidatorResult;
import org.springframework.security.oauth2.jose.jws.SignatureAlgorithm;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtException;
import org.springframework.security.oauth2.jwt.JwtIssuerValidator;
import org.springframework.security.oauth2.jwt.JwtTimestampValidator;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.security.oauth2.server.resource.web.DefaultBearerTokenResolver;
import org.springframework.security.oauth2.server.resource.web.authentication.BearerTokenAuthenticationFilter;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestTemplate;
import tools.jackson.databind.ObjectMapper;

@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(IdentityAuthorizationProperties.class)
class MonitoringSecurityConfiguration {
    private static final String INTEGRATIONS = "/api/v1/alert-integrations";
    private static final String ALERTS = "/api/v1/alerts";
    private static final String SERVICES = "/api/v1/services";
    private static final String[] HEALTH = {"/actuator/health", "/actuator/health/liveness", "/actuator/health/readiness"};
    private static final Set<String> LOOPBACK = Set.of("localhost", "127.0.0.1", "[::1]", "::1");

    @Bean
    HttpResilience httpResilience(Environment environment, MeterRegistry metrics) {
        return new HttpResilience(environment, metrics);
    }

    @Bean
    JdkClientHttpRequestFactory identityRequestFactory(IdentityAuthorizationProperties identity, Environment environment) {
        boolean local = environment.matchesProfiles("local-dev") && LOOPBACK.contains(identity.baseUrl().getHost());
        if (!identity.serviceToken().isEmpty() && !local && !"https".equals(identity.baseUrl().getScheme())) {
            throw new IllegalArgumentException("Monitoring requires HTTPS for Identity outside local loopback.");
        }
        var client = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NEVER)
                .connectTimeout(Duration.ofSeconds(2)).build();
        var factory = new JdkClientHttpRequestFactory(client);
        factory.setReadTimeout(Duration.ofSeconds(2));
        return factory;
    }

    @Bean
    JwtDecoder jwtDecoder(IdentityAuthorizationProperties identity, JdkClientHttpRequestFactory factory,
            HttpResilience resilience) {
        if (identity.serviceToken().isEmpty()) {
            return token -> { throw new JwtException("Session validation is unavailable."); };
        }
        var jwks = new RestTemplate(factory);
        jwks.setInterceptors(java.util.List.of(resilience.boundary(Operation.IDENTITY_JWKS).interceptor()));
        var decoder = NimbusJwtDecoder.withJwkSetUri(identity.baseUrl().resolve("/.well-known/jwks.json").toString())
                .jwsAlgorithm(SignatureAlgorithm.RS256).restOperations(jwks).build();
        decoder.setJwtValidator(new DelegatingOAuth2TokenValidator<>(
                new JwtTimestampValidator(Duration.ofSeconds(30)), new JwtIssuerValidator(identity.issuer()),
                jwt -> validateClaims(jwt, identity.audience())));
        return decoder;
    }

    private OAuth2TokenValidatorResult validateClaims(Jwt jwt, String audience) {
        try {
            for (String claim : List.of("sub", "sid", "jti")) {
                var value = jwt.getClaimAsString(claim);
                if (!UUID.fromString(value).toString().equalsIgnoreCase(value)) throw new IllegalArgumentException();
            }
            if (!jwt.getAudience().contains(audience) || jwt.getIssuedAt() == null || jwt.getExpiresAt() == null
                    || !jwt.getExpiresAt().isAfter(jwt.getIssuedAt())
                    || jwt.getIssuedAt().isAfter(Instant.now().plusSeconds(30))) throw new IllegalArgumentException();
            String organization = jwt.getClaimAsString("org_id");
            String role = jwt.getClaimAsString("role");
            if ((organization == null) != (role == null)) throw new IllegalArgumentException();
            if (organization != null) {
                if (!UUID.fromString(organization).toString().equalsIgnoreCase(organization)) throw new IllegalArgumentException();
                MonitoringRole.valueOf(role);
            }
            return OAuth2TokenValidatorResult.success();
        } catch (RuntimeException invalid) {
            return OAuth2TokenValidatorResult.failure(new OAuth2Error("invalid_token", "Required token claims are invalid.", null));
        }
    }

    @Bean
    SecurityFilterChain security(HttpSecurity http, ObjectMapper json, IdentityAuthorizationProperties properties,
            JdkClientHttpRequestFactory factory, HttpResilience resilience) throws Exception {
        var identity = RestClient.builder().requestFactory(factory)
                .requestInterceptor(resilience.boundary(Operation.IDENTITY_SESSION).interceptor()).build();
        var bearer = new DefaultBearerTokenResolver();
        var healthPaths = Set.of(HEALTH);
        org.springframework.security.web.AuthenticationEntryPoint entryPoint = (request, response, failure) -> {
            if (request.getServletPath().startsWith("/actuator/")) {
                MonitoringProblems.write(response, json, HttpStatus.NOT_FOUND, "Endpoint not found.");
                return;
            }
            boolean unavailable = failure instanceof AuthenticationServiceException;
            MonitoringProblems.write(response, json, unavailable ? HttpStatus.SERVICE_UNAVAILABLE : HttpStatus.UNAUTHORIZED,
                    unavailable ? "Token validation is unavailable." : "A valid access token is required.");
        };
        return http
                // Monitoring never authenticates through cookies.
                .csrf(AbstractHttpConfigurer::disable)
                .formLogin(AbstractHttpConfigurer::disable)
                .httpBasic(AbstractHttpConfigurer::disable)
                .logout(AbstractHttpConfigurer::disable)
                .requestCache(AbstractHttpConfigurer::disable)
                .sessionManagement(sessions -> sessions.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .exceptionHandling(errors -> errors.authenticationEntryPoint(entryPoint)
                        .accessDeniedHandler((request, response, failure) -> {
                            boolean actuator = request.getServletPath().startsWith("/actuator/");
                            MonitoringProblems.write(response, json, actuator ? HttpStatus.NOT_FOUND : HttpStatus.FORBIDDEN,
                                    actuator ? "Endpoint not found." : "Access is denied.");
                        }))
                .oauth2ResourceServer(oauth -> oauth.authenticationEntryPoint(entryPoint)
                        .withObjectPostProcessor(new ObjectPostProcessor<BearerTokenAuthenticationFilter>() {
                            @Override
                            public <T extends BearerTokenAuthenticationFilter> T postProcess(T filter) {
                                filter.setAuthenticationFailureHandler(entryPoint::commence);
                                return filter;
                            }
                        })
                        .bearerTokenResolver(request -> healthPaths.contains(request.getServletPath()) ? null : bearer.resolve(request))
                        .jwt(jwt -> jwt.jwtAuthenticationConverter(token -> {
                            String role = token.getClaimAsString("role");
                            return new JwtAuthenticationToken(token, role == null ? List.of() : List.of(new SimpleGrantedAuthority(role)));
                        })))
                .addFilterAfter(new LiveSessionFilter(identity, properties, json), BearerTokenAuthenticationFilter.class)
                .authorizeHttpRequests(auth -> auth
                        .requestMatchers(HttpMethod.GET, HEALTH).permitAll()
                        .requestMatchers(HttpMethod.GET, INTEGRATIONS, INTEGRATIONS + "/*").hasAnyAuthority("OWNER","ADMIN","ENGINEER","VIEWER")
                        .requestMatchers(HttpMethod.POST, INTEGRATIONS, INTEGRATIONS + "/*/rotate-token").hasAnyAuthority("OWNER","ADMIN")
                        .requestMatchers(HttpMethod.DELETE, INTEGRATIONS + "/*").hasAnyAuthority("OWNER","ADMIN")
                        .requestMatchers(HttpMethod.GET, ALERTS, ALERTS + "/*", ALERTS + "/*/occurrences")
                                .hasAnyAuthority("OWNER", "ADMIN", "ENGINEER", "VIEWER")
                        .requestMatchers(HttpMethod.POST, ALERTS + "/*/acknowledge", ALERTS + "/*/unacknowledge")
                                .hasAnyAuthority("OWNER", "ADMIN", "ENGINEER")
                        .requestMatchers(HttpMethod.GET, SERVICES, SERVICES + "/*", SERVICES + "/*/health-check",
                                SERVICES + "/*/health", SERVICES + "/*/health/history").hasAnyAuthority("OWNER", "ADMIN", "ENGINEER", "VIEWER")
                        .requestMatchers(HttpMethod.DELETE, SERVICES + "/*").hasAnyAuthority("OWNER", "ADMIN")
                        .requestMatchers(HttpMethod.POST, SERVICES, SERVICES + "/*/pause", SERVICES + "/*/resume")
                                .hasAnyAuthority("OWNER", "ADMIN", "ENGINEER")
                        .requestMatchers(HttpMethod.PATCH, SERVICES + "/*").hasAnyAuthority("OWNER", "ADMIN", "ENGINEER")
                        .requestMatchers(HttpMethod.PUT, SERVICES + "/*/health-check").hasAnyAuthority("OWNER", "ADMIN", "ENGINEER")
                        .anyRequest().denyAll())
                .build();
    }
}
