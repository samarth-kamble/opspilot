package com.opspilot.gateway.security;

import java.nio.charset.StandardCharsets;
import java.util.*;
import org.springframework.http.*;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;
import tools.jackson.databind.ObjectMapper;

@Component
public class GatewayProblems {
    public static final String CORRELATION="opspilot.correlation";
    private final ObjectMapper json;
    public GatewayProblems(ObjectMapper json){this.json=json;}
    public Mono<Void> write(ServerWebExchange exchange,int status,String detail,long retry){
        if(exchange.getResponse().isCommitted())return Mono.error(new GatewayFailure(status,detail,retry));
        var response=exchange.getResponse();response.setStatusCode(HttpStatusCode.valueOf(status));
        response.getHeaders().setContentType(MediaType.APPLICATION_PROBLEM_JSON);response.getHeaders().setCacheControl("no-store");
        if(status==401)response.getHeaders().set(HttpHeaders.WWW_AUTHENTICATE,"Bearer");
        if(retry>0)response.getHeaders().set(HttpHeaders.RETRY_AFTER,Long.toString(retry));
        String id=exchange.getAttributeOrDefault(CORRELATION,UUID.randomUUID().toString());response.getHeaders().set("X-Correlation-ID",id);
        byte[] bytes=json.writeValueAsString(Map.of("type","about:blank","title",HttpStatus.valueOf(status).getReasonPhrase(),"status",status,
                "detail",detail,"instance",exchange.getRequest().getPath().value(),"correlationId",id)).getBytes(StandardCharsets.UTF_8);
        return response.writeWith(Mono.just(response.bufferFactory().wrap(bytes)));
    }
}
