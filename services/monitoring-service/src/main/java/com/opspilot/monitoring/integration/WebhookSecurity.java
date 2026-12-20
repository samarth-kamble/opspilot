package com.opspilot.monitoring.integration;

import java.io.IOException;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
import java.util.regex.Pattern;
import com.opspilot.monitoring.exception.MonitoringProblems;
import io.micrometer.core.instrument.MeterRegistry;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.AnonymousAuthenticationFilter;
import org.springframework.web.ErrorResponseException;
import org.springframework.web.filter.OncePerRequestFilter;
import tools.jackson.databind.ObjectMapper;

@Configuration
class WebhookSecurity {
    private static final Pattern PATH=Pattern.compile("/api/v1/alert-integrations/([0-9a-fA-F]{8}(?:-[0-9a-fA-F]{4}){3}-[0-9a-fA-F]{12})/events");
    private static final Pattern BEARER=Pattern.compile("(?i:Bearer) ([A-Za-z0-9_-]{43})");
    static final String DIGEST=WebhookSecurity.class.getName()+".credential";

    @Bean @Order(1)
    SecurityFilterChain webhookChain(HttpSecurity http,IntegrationManagement integrations,ObjectMapper json,MeterRegistry metrics) throws Exception {
        var filter=new OncePerRequestFilter() {
            @Override protected void doFilterInternal(HttpServletRequest request,HttpServletResponse response,FilterChain chain)
                    throws ServletException,IOException {
                try {
                    var values=Collections.list(request.getHeaders("Authorization"));
                    var match=BEARER.matcher(values.size()==1?values.getFirst():"");
                    if (!match.matches()) throw IntegrationManagement.unauthorized();
                    var path=PATH.matcher(request.getServletPath());
                    if (!path.matches()) throw IntegrationManagement.unauthorized();
                    UUID integration=UUID.fromString(path.group(1));
                    byte[] digest=WebhookDigests.credential(match.group(1));
                    integrations.admit(integration,digest);
                    var contentType=request.getContentType();
                    if (contentType==null || !"application/json".equalsIgnoreCase(contentType.split(";",2)[0].strip())) {
                        throw new MonitoringProblems.Rejected(HttpStatus.UNSUPPORTED_MEDIA_TYPE,"Use application/json.");
                    }
                    request.setAttribute(DIGEST,digest);
                    SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
                            integration,null,List.of(new SimpleGrantedAuthority("WEBHOOK_DELIVERY"))));
                    chain.doFilter(request,response);
                } catch (MonitoringProblems.Rejected denied) {
                    MonitoringProblems.write(response,json,denied.status(),denied.getMessage());
                } catch (ErrorResponseException limit) {
                    response.setHeader("Retry-After",limit.getHeaders().getFirst("Retry-After"));
                    MonitoringProblems.write(response,json,HttpStatus.TOO_MANY_REQUESTS,"Integration request limit reached.");
                } catch (DataAccessException unavailable) {
                    MonitoringProblems.write(response,json,HttpStatus.SERVICE_UNAVAILABLE,"Webhook ingress unavailable.");
                } finally {
                    int status=response.getStatus();
                    if(status>=400) metrics.counter("monitoring.webhook.deliveries","outcome",
                            status==409?"conflicting":status>=500?"failed":"rejected").increment();
                    request.removeAttribute(DIGEST);
                    SecurityContextHolder.clearContext();
                }
            }
        };
        return http.securityMatcher(r->"POST".equals(r.getMethod()) && PATH.matcher(r.getServletPath()).matches())
                .csrf(AbstractHttpConfigurer::disable).httpBasic(AbstractHttpConfigurer::disable)
                .formLogin(AbstractHttpConfigurer::disable).logout(AbstractHttpConfigurer::disable)
                .requestCache(AbstractHttpConfigurer::disable)
                .sessionManagement(s->s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(a->a.anyRequest().hasAuthority("WEBHOOK_DELIVERY"))
                .addFilterBefore(filter,AnonymousAuthenticationFilter.class).build();
    }
}
