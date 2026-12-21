package com.opspilot.identity.security;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.context.SecurityContextHolderFilter;
import tools.jackson.databind.ObjectMapper;
import com.opspilot.identity.config.SessionSecurityProperties;
import com.opspilot.identity.session.service.SessionLifecycleService;
import org.springframework.web.filter.CorsFilter;
import org.springframework.security.oauth2.server.resource.web.DefaultBearerTokenResolver;
import org.springframework.security.web.access.intercept.AuthorizationFilter;
import org.springframework.web.cors.*;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import java.util.List;

@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties({SessionSecurityProperties.class, com.opspilot.identity.config.IdentityGatewayProperties.class})
public class SecurityConfig {
        @Bean
        SecurityFilterChain securityFilterChain(HttpSecurity http, ObjectMapper json,
                        SessionSecurityProperties properties, SessionLifecycleService sessions,
                        com.opspilot.identity.config.IdentityGatewayProperties gateway, org.springframework.core.env.Environment environment) throws Exception {
                var bearerTokens = new DefaultBearerTokenResolver();
                var denied = ProblemDetail.forStatusAndDetail(HttpStatus.FORBIDDEN,
                                "Access to this endpoint is denied.");
                return http
                                // Cookie operations use mandatory Origin + non-simple-header checks
                                // below. Session administration authenticates only via Bearer headers.
                                .csrf(csrf -> csrf.ignoringRequestMatchers("/internal/v1/identity/sessions/validate", "/internal/v1/identity/incident-assignees/validate", "/api/v1/auth/register",
                                                "/api/v1/auth/login",
                                                "/api/v1/auth/verify-email", "/api/v1/auth/resend-verification",
                                                "/api/v1/auth/forgot-password", "/api/v1/auth/reset-password", "/api/v1/auth/oauth/**",
                                                "/api/v1/auth/refresh", "/api/v1/auth/logout",
                                                "/api/v1/auth/logout-all", "/api/v1/auth/sessions/**",
                                                "/api/v1/organizations", "/api/v1/organizations/**",
                                                "/api/v1/invitations/accept", "/api/v1/invitations/reject"))
                                .cors(cors -> {
                                })
                                .addFilterBefore(new CookieRequestProtectionFilter(properties, json), CorsFilter.class)
                                .addFilterBefore(new SessionRevocationFilter(sessions, json), AuthorizationFilter.class)
                                .addFilterBefore(new TrustedGatewayRequestFilter(gateway, json, environment), org.springframework.security.oauth2.server.resource.web.authentication.BearerTokenAuthenticationFilter.class)
                                .addFilterBefore(new AuthCacheControlFilter(), SecurityContextHolderFilter.class)
                                .sessionManagement(session -> session
                                                .sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                                .requestCache(AbstractHttpConfigurer::disable)
                                .formLogin(AbstractHttpConfigurer::disable)
                                .httpBasic(AbstractHttpConfigurer::disable)
                                .logout(AbstractHttpConfigurer::disable)
                                .authorizeHttpRequests(auth -> auth
                                                .requestMatchers(HttpMethod.POST, "/internal/v1/identity/sessions/validate", "/internal/v1/identity/incident-assignees/validate").authenticated()
                                                .requestMatchers(HttpMethod.POST, "/api/v1/auth/register",
                                                                "/api/v1/auth/login",
                                                                "/api/v1/auth/verify-email", "/api/v1/auth/resend-verification",
                                                                "/api/v1/auth/forgot-password", "/api/v1/auth/reset-password",
                                                                "/api/v1/auth/refresh", "/api/v1/auth/logout")
                                                .permitAll()
                                                .requestMatchers(HttpMethod.POST, "/api/v1/auth/logout-all")
                                                .authenticated()
                                                .requestMatchers(HttpMethod.GET, "/api/v1/auth/sessions")
                                                .authenticated()
                                                .requestMatchers(HttpMethod.DELETE, "/api/v1/auth/sessions/*")
                                                .authenticated()
                                                .requestMatchers(HttpMethod.POST, "/api/v1/organizations",
                                                                "/api/v1/organizations/*/activate", "/api/v1/organizations/*/transfer-ownership").authenticated()
                                                .requestMatchers(HttpMethod.GET, "/api/v1/organizations",
                                                                "/api/v1/organizations/*", "/api/v1/organizations/*/members").authenticated()
                                                .requestMatchers(HttpMethod.PATCH, "/api/v1/organizations/*",
                                                                "/api/v1/organizations/*/members/*").authenticated()
                                                .requestMatchers(HttpMethod.DELETE, "/api/v1/organizations/*",
                                                                "/api/v1/organizations/*/members/*").authenticated()
                                                .requestMatchers(HttpMethod.POST, "/api/v1/organizations/*/invitations",
                                                                "/api/v1/organizations/*/invitations/*/resend",
                                                                "/api/v1/invitations/accept", "/api/v1/invitations/reject").authenticated()
                                                .requestMatchers(HttpMethod.GET, "/api/v1/organizations/*/invitations").authenticated()
                                                .requestMatchers(HttpMethod.DELETE, "/api/v1/organizations/*/invitations/*").authenticated()
                                                .requestMatchers(HttpMethod.GET, "/.well-known/jwks.json").permitAll()
                                                .requestMatchers(HttpMethod.GET, "/actuator/health",
                                                                "/actuator/health/liveness",
                                                                "/actuator/health/readiness")
                                                .permitAll()
                                                 .requestMatchers(HttpMethod.GET, "/api/v1/auth/oauth/*/authorize", "/api/v1/auth/oauth/*/callback").permitAll()
                                                .requestMatchers(HttpMethod.POST, "/api/v1/auth/oauth/exchange").permitAll()
                                                .requestMatchers(HttpMethod.POST, "/api/v1/auth/oauth/reauthenticate", "/api/v1/auth/oauth/*/reauthenticate", "/api/v1/auth/oauth/*/link").authenticated()
                                                .requestMatchers(HttpMethod.GET, "/api/v1/auth/oauth/accounts").authenticated()
                                                .requestMatchers(HttpMethod.DELETE, "/api/v1/auth/oauth/accounts/*").authenticated()
                                                .anyRequest().denyAll())
                                .oauth2ResourceServer(resource -> resource
                                                .bearerTokenResolver(request -> {
                                                        // These are cookie-only operations. Stale/malformed
                                                        // Authorization headers must not break refresh or logout.
                                                        if (request.getMethod().equals("POST") &&
                                                                        (request.getServletPath()
                                                                                        .equals("/api/v1/auth/refresh")
                                                                                        || request.getServletPath()
                                                                                                        .equals("/api/v1/auth/logout")
                                                                                        || request.getServletPath().equals("/api/v1/auth/oauth/exchange")))
                                                                return null;
                                                        return bearerTokens.resolve(request);
                                                })
                                                .jwt(jwt -> {
                                                })
                                                .authenticationEntryPoint((request, response, failure) -> {
                                                        response.setStatus(401);
                                                        response.setHeader("WWW-Authenticate", "Bearer");
                                                        response.setContentType(
                                                                        MediaType.APPLICATION_PROBLEM_JSON_VALUE);
                                                        json.writeValue(response.getOutputStream(),
                                                                        ProblemDetail.forStatusAndDetail(
                                                                                        HttpStatus.UNAUTHORIZED,
                                                                                        "Invalid access token."));
                                                }))
                                .exceptionHandling(errors -> errors
                                                .authenticationEntryPoint((request, response, failure) -> {
                                                        if (request.getServletPath().startsWith("/internal/")
                                                                        || request.getServletPath().startsWith("/api/v1/auth/oauth/")
                                                                        || request.getServletPath().startsWith("/api/v1/invitations/")
                                                                        || request.getServletPath().startsWith("/api/v1/organizations")
                                                                        || request.getServletPath().equals("/api/v1/auth/logout-all")
                                                                        || request.getServletPath().startsWith(
                                                                                        "/api/v1/auth/sessions")) {
                                                                response.setStatus(401);
                                                                response.setContentType(
                                                                                MediaType.APPLICATION_PROBLEM_JSON_VALUE);
                                                                json.writeValue(response.getOutputStream(),
                                                                                ProblemDetail.forStatusAndDetail(
                                                                                                HttpStatus.UNAUTHORIZED,
                                                                                                "A valid access token is required."));
                                                                return;
                                                        }
                                                        response.setStatus(403);
                                                        response.setContentType(
                                                                        MediaType.APPLICATION_PROBLEM_JSON_VALUE);
                                                        json.writeValue(response.getOutputStream(), denied);
                                                })
                                                .accessDeniedHandler((request, response, failure) -> {
                                                        response.setStatus(403);
                                                        response.setContentType(
                                                                        MediaType.APPLICATION_PROBLEM_JSON_VALUE);
                                                        json.writeValue(response.getOutputStream(), denied);
                                                }))
                                .build();
        }

        @Bean
        CorsConfigurationSource corsConfigurationSource(SessionSecurityProperties properties) {
                CorsConfiguration cors = new CorsConfiguration();
                cors.setAllowedOrigins(properties.allowedOrigins());
                cors.setAllowedMethods(List.of("GET", "POST", "PATCH", "DELETE"));
                cors.setAllowedHeaders(List.of("Authorization", "Content-Type", "X-OpsPilot-CSRF"));
                cors.setExposedHeaders(List.of("Retry-After"));
                cors.setAllowCredentials(true);
                cors.setMaxAge(600L);
                UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
                source.registerCorsConfiguration("/api/v1/auth/**", cors);
                source.registerCorsConfiguration("/api/v1/organizations/**", cors);
                source.registerCorsConfiguration("/api/v1/invitations/**", cors);
                return source;
        }

        @Bean
        UserDetailsService unavailableUserDetailsService() {
                // Prevent Boot from creating/logging a generated development password.
                // No login mechanism is enabled by this configuration.
                return username -> {
                        throw new UsernameNotFoundException("Interactive authentication is not enabled.");
                };
        }
}
