package com.opspilot.identity.security;

import com.opspilot.identity.config.IdentityGatewayProperties;
import jakarta.servlet.*;
import jakarta.servlet.http.*;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Collections;
import org.springframework.core.env.Environment;
import org.springframework.http.*;
import org.springframework.web.filter.OncePerRequestFilter;
import tools.jackson.databind.ObjectMapper;

/** Only an authenticated gateway may supply socket-peer metadata; this never replaces user authorization. */
public class TrustedGatewayRequestFilter extends OncePerRequestFilter {
    private final IdentityGatewayProperties properties;
    private final ObjectMapper json;
    private final boolean local;
    public TrustedGatewayRequestFilter(IdentityGatewayProperties properties, ObjectMapper json, Environment environment) {
        this.properties = properties; this.json = json; local = environment.matchesProfiles("local-dev");
    }
    @Override protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        var values = Collections.list(request.getHeaders("X-OpsPilot-Service-Credential"));
        boolean internal = request.getServletPath().startsWith("/internal/");
        if (values.isEmpty() && !internal) { chain.doFilter(request, response); return; }
        boolean session = "/internal/v1/identity/sessions/validate".equals(request.getServletPath());
        boolean assignee = "/internal/v1/identity/incident-assignees/validate".equals(request.getServletPath());
        boolean incident = matches(properties.incidentToken(), values);
        if (assignee && !incident) { reject(response, 403); return; }
        if ("POST".equals(request.getMethod()) && ((session && matches(properties.monitoringToken(), values))
                || (incident && (session || assignee)))) {
            if (!local && !request.isSecure()) { reject(response, 403); return; }
            // Domain services cannot assert client IP metadata.
            chain.doFilter(request, response);
            return;
        }
        if (properties.serviceToken().isEmpty()) { reject(response, 503); return; }
        boolean valid = matches(properties.serviceToken(), values);
        if (!valid || (!local && !request.isSecure())) { reject(response, 403); return; }
        var ips = Collections.list(request.getHeaders("X-OpsPilot-Client-IP"));
        if (ips.isEmpty()) { chain.doFilter(request, response); return; }
        if (ips.size() != 1 || !numericIp(ips.getFirst())) { reject(response, 400); return; }
        String ip = ips.getFirst();
        chain.doFilter(new HttpServletRequestWrapper(request) {
            @Override public String getRemoteAddr() { return ip; }
            @Override public String getRemoteHost() { return ip; }
        }, response);
    }
    private boolean matches(String credential, java.util.List<String> values) {
        return !credential.isEmpty() && values.size() == 1 && MessageDigest.isEqual(
                credential.getBytes(StandardCharsets.UTF_8), values.getFirst().getBytes(StandardCharsets.UTF_8));
    }
    private boolean numericIp(String ip) {
        if (ip.length() > 45) return false;
        if (ip.matches("[0-9]{1,3}(\\.[0-9]{1,3}){3}")) {
            for (String part : ip.split("\\.")) if (Integer.parseInt(part) > 255) return false;
            return true;
        }
        // ':' guarantees a literal IPv6 parse; hostnames and zone IDs are rejected before parsing.
        if (!ip.contains(":") || !ip.matches("[0-9a-fA-F:.]+")) return false;
        try { return java.net.InetAddress.getByName(ip) instanceof java.net.Inet6Address; }
        catch (java.net.UnknownHostException invalid) { return false; }
    }
    private void reject(HttpServletResponse response, int status) throws IOException {
        response.setStatus(status); response.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
        response.setHeader(HttpHeaders.CACHE_CONTROL, "no-store");
        if (status == 503) response.setHeader(HttpHeaders.RETRY_AFTER, "5");
        json.writeValue(response.getOutputStream(), ProblemDetail.forStatusAndDetail(HttpStatus.valueOf(status),
                status == 503 ? "Internal service authentication is unavailable." : "Internal service authentication failed."));
    }
}
