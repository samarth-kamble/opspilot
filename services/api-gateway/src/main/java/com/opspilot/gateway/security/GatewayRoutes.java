package com.opspilot.gateway.security;

import java.util.*;
import org.springframework.http.HttpMethod;
import org.springframework.http.server.PathContainer;
import org.springframework.stereotype.Component;
import org.springframework.web.util.pattern.*;

/** Explicit public contract allowlist, independent of the upstream's internal APIs. */
@Component
public class GatewayRoutes {
    public enum Access { PUBLIC, COOKIE, PROTECTED, WEBHOOK, HEALTH }
    public enum Target { IDENTITY, MONITORING, INCIDENT, LOCAL }
    public record Route(HttpMethod method, PathPattern path, Access access, boolean oauthInitiation, Target target) {}
    private final List<Route> routes=new ArrayList<>();
    public GatewayRoutes(){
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
        String services = "/api/v1/services";
        String service = services + "/{id}";
        for (String method : List.of("GET", "POST")) monitoring(method, services);
        for (String method : List.of("GET", "PATCH", "DELETE")) monitoring(method, service);
        for (String method : List.of("GET", "PUT")) monitoring(method, service + "/health-check");
        for (String action : List.of("pause", "resume")) monitoring("POST", service + "/" + action);
        monitoring("GET", service + "/health");
        monitoring("GET", service + "/health/history");
        String uuid = "/{id:[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}}";
        String incidents = "/api/v1/incidents";
        String incident = incidents + uuid;
        for (String method : List.of("GET", "POST")) {
            incident(method, incidents);
            incident(method, incident + "/alerts");
        }
        incident("GET", incident);
        incident("PATCH", incident);
        incident("PATCH", incident + "/status");
        incident("PUT", incident + "/assignment");
        incident("GET", incident + "/timeline");
        incident("POST", incident + "/notes");
        String alerts = "/api/v1/alerts";
        monitoring("GET", alerts);
        monitoring("GET", alerts + uuid);
        monitoring("GET", alerts + uuid + "/occurrences");
        monitoring("POST", alerts + uuid + "/acknowledge");
        monitoring("POST", alerts + uuid + "/unacknowledge");
        String integrations = "/api/v1/alert-integrations";
        monitoring("POST", integrations);
        monitoring("GET", integrations);
        monitoring("GET", integrations + uuid);
        monitoring("DELETE", integrations + uuid);
        monitoring("POST", integrations + uuid + "/rotate-token");
        add("POST", integrations + uuid + "/events", Access.WEBHOOK, false, Target.MONITORING);
    }
    private void add(String method, String path, Access access, boolean oauth) {
        add(method, path, access, oauth, access == Access.HEALTH ? Target.LOCAL : Target.IDENTITY);
    }
    private void incident(String method, String path) {
        add(method, path, Access.PROTECTED, false, Target.INCIDENT);
    }
    private void monitoring(String method, String path) {
        add(method, path, Access.PROTECTED, false, Target.MONITORING);
    }
    private void add(String method, String path, Access access, boolean oauth, Target target) {
        routes.add(new Route(HttpMethod.valueOf(method), PathPatternParser.defaultInstance.parse(path), access, oauth, target));
    }
    public Optional<Route> find(HttpMethod method, String path) {
        var parsed = PathContainer.parsePath(path);
        return routes.stream().filter(route -> route.method().equals(method) && route.path().matches(parsed)
                && !(path.contains("%") && (route.target() == Target.INCIDENT
                        || route.path().getPatternString().startsWith("/api/v1/alert")))).findFirst();
    }
    public List<Route> all(){return List.copyOf(routes);}
}
