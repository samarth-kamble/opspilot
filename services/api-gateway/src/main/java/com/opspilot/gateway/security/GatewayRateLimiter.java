package com.opspilot.gateway.security;

import java.util.*;
import com.opspilot.gateway.config.GatewayProperties;
import org.springframework.core.io.ClassPathResource;
import org.springframework.data.redis.core.ReactiveStringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Mono;

@Component
public class GatewayRateLimiter {
    private final ReactiveStringRedisTemplate redis;
    private final GatewayProperties properties;
    private final DefaultRedisScript<Long> script=new DefaultRedisScript<>();
    public GatewayRateLimiter(ReactiveStringRedisTemplate redis,GatewayProperties properties){
        this.redis=redis;this.properties=properties;script.setLocation(new ClassPathResource("redis/gateway-limit.lua"));script.setResultType(Long.class);
    }
    public Mono<Void> check(String bucket,String identity,int limit){
        String digest;
        try{digest=HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(identity.getBytes(java.nio.charset.StandardCharsets.UTF_8)));}
        catch(java.security.NoSuchAlgorithmException impossible){return Mono.error(new IllegalStateException(impossible));}
        return redis.execute(script,List.of("opspilot:gateway:"+bucket+":"+digest),List.of(Integer.toString(limit),Integer.toString(properties.windowSeconds()*1000)))
                .single().onErrorMap(error->new GatewayFailure(503,"Gateway rate limiting is unavailable.",5))
                .flatMap(retry->{if(retry==null||retry<0)return Mono.error(new GatewayFailure(503,"Gateway rate limiting is unavailable.",5));
                    if(retry>0)return Mono.error(new GatewayFailure(429,"Too many requests.",Math.max(1,(retry+999)/1000)));return Mono.empty();});
    }
}
