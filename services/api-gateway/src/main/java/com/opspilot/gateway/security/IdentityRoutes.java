package com.opspilot.gateway.security;

import java.util.*;
import org.springframework.http.HttpMethod;
import org.springframework.http.server.PathContainer;
import org.springframework.stereotype.Component;
import org.springframework.web.util.pattern.*;

/** Explicit public contract allowlist, independent of the upstream's internal APIs. */
@Component
public class IdentityRoutes {
    public enum Access { PUBLIC, COOKIE, PROTECTED, HEALTH }
    public record Route(HttpMethod method, PathPattern path, Access access, boolean oauthInitiation) {}
    private final List<Route> routes=new ArrayList<>();
    public IdentityRoutes(){
        for(String path:List.of("register","login","verify-email","resend-verification","forgot-password","reset-password"))add("POST","/api/v1/auth/"+path,Access.PUBLIC,false);
        for(String path:List.of("refresh","logout","oauth/exchange"))add("POST","/api/v1/auth/"+path,Access.COOKIE,false);
        add("POST","/api/v1/auth/logout-all",Access.PROTECTED,false);add("GET","/api/v1/auth/sessions",Access.PROTECTED,false);
        add("DELETE","/api/v1/auth/sessions/{id}",Access.PROTECTED,false);
        String org="/api/v1/organizations";
        for(String method:List.of("GET","POST"))add(method,org,Access.PROTECTED,false);
        for(String method:List.of("GET","PATCH","DELETE"))add(method,org+"/{id}",Access.PROTECTED,false);
        for(String path:List.of("activate","transfer-ownership"))add("POST",org+"/{id}/"+path,Access.PROTECTED,false);
        add("GET",org+"/{id}/members",Access.PROTECTED,false);
        for(String method:List.of("PATCH","DELETE"))add(method,org+"/{id}/members/{member}",Access.PROTECTED,false);
        for(String method:List.of("GET","POST"))add(method,org+"/{id}/invitations",Access.PROTECTED,false);
        add("POST",org+"/{id}/invitations/{invite}/resend",Access.PROTECTED,false);
        add("DELETE",org+"/{id}/invitations/{invite}",Access.PROTECTED,false);
        for(String path:List.of("accept","reject"))add("POST","/api/v1/invitations/"+path,Access.PROTECTED,false);
        String oauth="/api/v1/auth/oauth";
        add("GET",oauth+"/{provider:google|github}/authorize",Access.PUBLIC,true);
        add("GET",oauth+"/{provider:google|github}/callback",Access.PUBLIC,false);
        add("POST",oauth+"/reauthenticate",Access.PROTECTED,false);
        for(String path:List.of("reauthenticate","link"))add("POST",oauth+"/{provider:google|github}/"+path,Access.PROTECTED,true);
        add("GET",oauth+"/accounts",Access.PROTECTED,false);add("DELETE",oauth+"/accounts/{id}",Access.PROTECTED,false);
        add("GET","/.well-known/jwks.json",Access.PUBLIC,false);
        for(String path:List.of("health","health/liveness","health/readiness"))add("GET","/actuator/"+path,Access.HEALTH,false);
    }
    private void add(String method,String path,Access access,boolean oauth){routes.add(new Route(HttpMethod.valueOf(method),PathPatternParser.defaultInstance.parse(path),access,oauth));}
    public Optional<Route> find(HttpMethod method,String path){return routes.stream().filter(r->r.method().equals(method)&&r.path().matches(PathContainer.parsePath(path))).findFirst();}
    public List<Route> all(){return List.copyOf(routes);}
}
