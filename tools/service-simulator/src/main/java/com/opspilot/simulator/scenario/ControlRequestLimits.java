package com.opspilot.simulator.scenario;

import java.io.IOException;
import java.net.InetAddress;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.filter.OncePerRequestFilter;
import tools.jackson.databind.ObjectMapper;

import static org.springframework.http.MediaType.APPLICATION_PROBLEM_JSON_VALUE;

@Configuration(proxyBeanMethods = false)
class ControlRequestLimits {
    private static final int MAX_BODY_BYTES = 4096;

    @Bean
    FilterRegistrationBean<OncePerRequestFilter> controlRequestFilter(ObjectMapper json) {
        var filter = new OncePerRequestFilter() {
            @Override
            protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
                    throws ServletException, IOException {
                response.setHeader("Cache-Control", "no-store");
                String host = request.getServerName();
                boolean localHost = "localhost".equalsIgnoreCase(host) || "127.0.0.1".equals(host);
                if (!localHost || !InetAddress.ofLiteral(request.getRemoteAddr()).isLoopbackAddress()
                        || request.getHeader("Origin") != null) {
                    reject(response, HttpStatus.FORBIDDEN, "Use the local control endpoint.");
                    return;
                }
                long size = request.getContentLengthLong();
                if (size > MAX_BODY_BYTES) {
                    reject(response, HttpStatus.PAYLOAD_TOO_LARGE, "Control requests are limited to 4096 bytes.");
                    return;
                }
                boolean put = "PUT".equals(request.getMethod());
                if (request.getHeader("Transfer-Encoding") != null || (put ? size < 1 : size > 0)) {
                    reject(response, HttpStatus.BAD_REQUEST, "Supply a fixed-length JSON body only for scenario updates.");
                    return;
                }
                chain.doFilter(request, response);
            }

            private void reject(HttpServletResponse response, HttpStatus status, String detail) throws IOException {
                response.setStatus(status.value());
                response.setContentType(APPLICATION_PROBLEM_JSON_VALUE);
                json.writeValue(response.getOutputStream(), ProblemDetail.forStatusAndDetail(status, detail));
            }
        };
        var registration = new FilterRegistrationBean<OncePerRequestFilter>(filter);
        registration.addUrlPatterns("/control/*");
        return registration;
    }
}
