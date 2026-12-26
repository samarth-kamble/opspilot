package com.opspilot.gateway.security;

import java.nio.charset.StandardCharsets;
import java.util.*;
import com.opspilot.gateway.config.GatewayProperties;
import com.opspilot.resilience.CorrelationIds;
import org.slf4j.LoggerFactory;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.core.io.buffer.*;
import org.springframework.http.*;
import org.springframework.http.server.reactive.*;
import org.springframework.stereotype.Component;
import org.springframework.web.server.*;
import org.springframework.web.cors.reactive.CorsUtils;
import reactor.core.publisher.*;

@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
public class GatewayIngressFilter implements WebFilter {
    private static final org.slf4j.Logger LOG = LoggerFactory.getLogger(GatewayIngressFilter.class);
    private final GatewayProperties properties;
    private final GatewayRoutes routes;
    private final GatewayRateLimiter limiter;
    private final GatewayProblems problems;
    public GatewayIngressFilter(GatewayProperties properties,GatewayRoutes routes,GatewayRateLimiter limiter,GatewayProblems problems){
        this.properties=properties;this.routes=routes;this.limiter=limiter;this.problems=problems;
    }
    @Override public Mono<Void> filter(ServerWebExchange original,WebFilterChain chain){
        return Mono.defer(() -> {
            String id = CorrelationIds.resolve(original.getRequest().getHeaders().getOrEmpty(CorrelationIds.HEADER));
            original.getAttributes().put(GatewayProblems.CORRELATION, id);
            original.getResponse().beforeCommit(() -> {
                original.getResponse().getHeaders().set(CorrelationIds.HEADER, id);
                return Mono.empty();
            });
            return Mono.defer(() -> apply(original, chain, id))
                    .onErrorResume(GatewayFailure.class, e -> problems.write(original, e.status, e.getMessage(), e.retryAfter))
                    .contextWrite(context -> context.put(CorrelationIds.HEADER, id))
                    .doFinally(signal -> {
                        try (var ignored = CorrelationIds.bind(id)) {
                            LOG.debug("Gateway exchange outcome={} status={}", signal, original.getResponse().getStatusCode());
                        }
                    });
        });
    }
    private Mono<Void> apply(ServerWebExchange original, WebFilterChain chain, String id){
        var req=original.getRequest();var headers=req.getHeaders();
        int size=headers.headerSet().stream().mapToInt(e->e.getKey().length()+e.getValue().stream().mapToInt(v->v.getBytes(StandardCharsets.UTF_8).length).sum()).sum();
        if(size>properties.headerBytes())throw new GatewayFailure(431,"Request headers exceed the configured limit.");
        String path=req.getURI().getRawPath(),lower=path.toLowerCase(Locale.ROOT);
        if(path.contains(";")||path.contains("\\")||path.contains("//")||path.contains("..")
                ||path.contains("/./")||path.endsWith("/.")||lower.matches(".*%(?:2f|5c|2e|3b|00|25).*"))
            throw new GatewayFailure(400,"Invalid request path.");
        boolean preflight=CorsUtils.isPreFlightRequest(req);
        HttpMethod method=req.getMethod();
        if(method==HttpMethod.OPTIONS){
            if(!preflight||headers.getOrEmpty(HttpHeaders.ACCESS_CONTROL_REQUEST_METHOD).size()!=1)throw new GatewayFailure(403,"Preflight is not allowed.");
            try{method=HttpMethod.valueOf(headers.getFirst(HttpHeaders.ACCESS_CONTROL_REQUEST_METHOD));}catch(IllegalArgumentException invalid){throw new GatewayFailure(403,"Preflight is not allowed.");}
        }
        var route=routes.find(method,req.getPath().value()).orElseThrow(()->new GatewayFailure(403,"Endpoint is not allowed."));
        if (!preflight && method==HttpMethod.POST && route.target()==GatewayRoutes.Target.MONITORING
                && (path.equals("/api/v1/alert-integrations") || path.endsWith("/rotate-token"))) {
            original.getResponse().beforeCommit(() -> {
                original.getResponse().getHeaders().setCacheControl(CacheControl.noStore());
                return Mono.empty();
            });
        }
        List<String> origins=headers.getOrEmpty(HttpHeaders.ORIGIN);
        if(origins.size()>1||(!origins.isEmpty()&&!properties.allowedOrigins().contains(origins.getFirst())))throw new GatewayFailure(403,"Origin is not allowed.");
        if(preflight){
            var allowed=Set.of("authorization","content-type","x-opspilot-csrf","x-correlation-id");
            for(String value:headers.getAccessControlRequestHeaders())if(!allowed.contains(value.toLowerCase(Locale.ROOT)))throw new GatewayFailure(403,"Preflight headers are not allowed.");
        }
        boolean cookie=route.access()==GatewayRoutes.Access.COOKIE;
        boolean oauthMutation=req.getPath().value().startsWith("/api/v1/auth/oauth/")&&(req.getMethod()==HttpMethod.POST||req.getMethod()==HttpMethod.DELETE);
        if(!preflight&&(cookie||oauthMutation)){
            if(origins.size()!=1||headers.getOrEmpty("X-OpsPilot-CSRF").size()!=1||!"1".equals(headers.getFirst("X-OpsPilot-CSRF"))
                    ||"cross-site".equalsIgnoreCase(headers.getFirst("Sec-Fetch-Site"))||headers.getContentType()==null
                    ||!MediaType.APPLICATION_JSON.isCompatibleWith(headers.getContentType()))throw new GatewayFailure(403,"Cookie request protection failed.");
        }
        if(!cookie&&headers.getOrEmpty(HttpHeaders.AUTHORIZATION).size()>1)throw new GatewayFailure(400,"Ambiguous authorization header.");
        boolean webhook=route.access()==GatewayRoutes.Access.WEBHOOK;
        int bodyLimit=webhook?Math.min(properties.webhookBodyBytes(),properties.bodyBytes()):properties.bodyBytes();
        if(headers.getContentLength()>bodyLimit)throw new GatewayFailure(413,"Request body exceeds the configured limit.");
        var clean=req.mutate().headers(h->{
            for(String name:new ArrayList<>(h.headerNames()))if(spoofable(name))h.remove(name);
            if(cookie)h.remove(HttpHeaders.AUTHORIZATION);
            h.set(CorrelationIds.HEADER,id);
        }).build();
        var exchange=original.mutate().request(clean).build();
        Mono<Void> limit=Mono.empty();String ip=clientIp(exchange);
        if(!preflight&&route.access()!=GatewayRoutes.Access.HEALTH&&route.access()!=GatewayRoutes.Access.PROTECTED){
            if(webhook) {
                limit=limiter.check("webhook-global","all",properties.webhookGlobalLimit())
                        .then(limiter.check("webhook-client",ip,properties.webhookClientLimit()))
                        .then(Mono.fromRunnable(() -> validateWebhook(headers)));
            } else if(route.oauthInitiation())limit=limiter.check("oauth",ip,properties.oauthLimit());
            else if(req.getPath().value().equals("/.well-known/jwks.json"))limit=limiter.check("jwks",ip,properties.jwksLimit());
            else limit=limiter.check("public",ip,properties.publicLimit());
        }
        return limit.then(DataBufferUtils.join(clean.getBody(),bodyLimit).map(buffer->{
            byte[] bytes=new byte[buffer.readableByteCount()];buffer.read(bytes);DataBufferUtils.release(buffer);return bytes;
        }).defaultIfEmpty(new byte[0]).onErrorMap(DataBufferLimitException.class,e->new GatewayFailure(413,"Request body exceeds the configured limit.")))
                .flatMap(bytes->{ServerHttpRequest decorated=new ServerHttpRequestDecorator(clean){
                    @Override public Flux<DataBuffer> getBody(){return bytes.length==0?Flux.empty():Flux.defer(()->Flux.just(exchange.getResponse().bufferFactory().wrap(bytes)));}
                };return chain.filter(exchange.mutate().request(decorated).build());});
    }
    private static void validateWebhook(HttpHeaders headers) {
        String authorization=headers.getFirst(HttpHeaders.AUTHORIZATION);
        if(authorization==null || !authorization.matches("(?i:Bearer) [A-Za-z0-9_-]{43}"))
            throw new GatewayFailure(401,"A webhook credential is required.");
        if(headers.containsHeader(HttpHeaders.CONTENT_ENCODING) || headers.getOrEmpty(HttpHeaders.CONTENT_TYPE).size()!=1)
            throw new GatewayFailure(415,"Send unencoded application/json.");
        try {
            if(!MediaType.APPLICATION_JSON.equalsTypeAndSubtype(headers.getContentType()))
                throw new GatewayFailure(415,"Send unencoded application/json.");
        } catch(InvalidMediaTypeException invalid) {
            throw new GatewayFailure(415,"Send unencoded application/json.");
        }
    }
    public static String clientIp(ServerWebExchange exchange){var address=exchange.getRequest().getRemoteAddress();return address==null||address.getAddress()==null?"unknown":address.getAddress().getHostAddress();}
    private boolean spoofable(String name){String n=name.toLowerCase(Locale.ROOT);return n.equals("forwarded")||n.startsWith("x-forwarded-")||n.equals("x-real-ip")
            ||n.startsWith("x-internal-")||n.startsWith("x-auth-request-")||(n.startsWith("x-opspilot-")&&!n.equals("x-opspilot-csrf"))
            ||Set.of("x-user-id","x-identity-id","x-authenticated-user","x-tenant-id","x-organization-id","x-role","x-user-roles").contains(n);}
}
