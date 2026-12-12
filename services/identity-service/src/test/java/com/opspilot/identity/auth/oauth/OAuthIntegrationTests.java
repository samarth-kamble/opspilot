package com.opspilot.identity.auth.oauth;

import java.net.*;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import com.sun.net.httpserver.*;
import com.nimbusds.jose.*;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.*;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jwt.*;
import com.opspilot.identity.auth.token.OpaqueTokens;
import com.opspilot.identity.support.PostgresIntegrationTest;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.*;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ActiveProfiles("local-dev")
class OAuthIntegrationTests extends PostgresIntegrationTest {
    static final JsonMapper JSON=JsonMapper.builder().build();
    static final RSAKey KEY;
    static final HttpServer PROVIDER;
    static final Map<String,Fixture> CODES=new ConcurrentHashMap<>();
    static final Map<String,Fixture> ACCESS=new ConcurrentHashMap<>();
    static final AtomicLong GITHUB_ID=new AtomicLong(100);
    static final AtomicInteger TOKEN_CALLS=new AtomicInteger();
    static {
        try {
            KEY=new RSAKeyGenerator(2048).keyID("mock-google").generate();
            PROVIDER=HttpServer.create(new InetSocketAddress("127.0.0.1",0),0);
            PROVIDER.createContext("/",OAuthIntegrationTests::provider);
            PROVIDER.start();
        }catch(Exception failure){throw new ExceptionInInitializerError(failure);}
    }
    static String base(){return "http://127.0.0.1:"+PROVIDER.getAddress().getPort();}
    @DynamicPropertySource static void oauthProperties(DynamicPropertyRegistry registry){
        for(String p:List.of("google","github")){
            registry.add("identity.oauth.providers."+p+".enabled",()->true);
            registry.add("identity.oauth.providers."+p+".callback-url",()->"http://localhost:8081/api/v1/auth/oauth/"+p+"/callback");
            registry.add("identity.oauth.providers."+p+".client-id",()->"mock-"+p);
            registry.add("identity.oauth.providers."+p+".client-secret",()->"synthetic-test-secret");
            registry.add("identity.oauth.providers."+p+".authorization-uri",()->base()+"/authorize/"+p);
            registry.add("identity.oauth.providers."+p+".token-uri",()->base()+"/token/"+p);
        }
        registry.add("identity.oauth.providers.google.jwks-uri",()->base()+"/jwks");
        registry.add("identity.oauth.providers.google.issuer",()->base()+"/issuer");
        registry.add("identity.oauth.providers.github.user-uri",()->base()+"/user");
        registry.add("identity.oauth.providers.github.emails-uri",()->base()+"/emails");
        registry.add("identity.oauth.browser-limit",()->10);
    }
    @LocalServerPort int port;
    @Autowired JdbcTemplate jdbc;
    @Autowired JsonMapper json;
    @MockitoSpyBean StringRedisTemplate redis;
    @MockitoSpyBean com.opspilot.identity.account.repository.AccountRepository accounts;
    static final String PASSWORD="secure-oauth-test-passphrase";
    static class Fixture {
        String provider,subject,email,name="Provider <User>",challenge,nonce,hostedDomain;
        boolean verified=true,primary=true,badPkce,badNonce,expired,badIssuer,badAudience,badSignature,unavailable;
        Fixture(String provider){this.provider=provider;subject=provider.equals("google")?UUID.randomUUID().toString():Long.toString(GITHUB_ID.incrementAndGet());email="oauth-"+UUID.randomUUID()+ (provider.equals("google")?"@gmail.com":"@example.test");}
    }
    record Started(String provider,String state,Map<String,String> parameters) {}
    class Browser implements AutoCloseable {
        final CookieManager cookies=new CookieManager(null,CookiePolicy.ACCEPT_ALL);
        final HttpClient client=HttpClient.newBuilder().cookieHandler(cookies).followRedirects(HttpClient.Redirect.NEVER).build();
        String jwt;
        UUID user;
        HttpResponse<String> call(String method,String path,Object body,boolean auth,int expected)throws Exception{
            var builder=HttpRequest.newBuilder(URI.create("http://127.0.0.1:"+port+path)).timeout(Duration.ofSeconds(20));
            if(auth)builder.header("Authorization","Bearer "+jwt);
            if(!method.equals("GET"))builder.header("Origin","http://localhost:3000").header("X-OpsPilot-CSRF","1").header("Content-Type","application/json");
            var response=client.send(builder.method(method,body==null?HttpRequest.BodyPublishers.noBody():HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body))).build(),HttpResponse.BodyHandlers.ofString());
            assertThat(response.statusCode()).as("OAuth HTTP status, endpoint %s",path.split("\\?")[0]).isEqualTo(expected);
            assertThat(response.headers().firstValue("cache-control").orElse("")).contains("no-store");
            return response;
        }
        Started start(String provider)throws Exception{
            return started(provider,call("GET","/api/v1/auth/oauth/"+provider+"/authorize",null,false,302).headers().firstValue("location").orElseThrow());
        }
        String callback(Started flow,Fixture fixture)throws Exception{
            return callback(flow,fixture,303);
        }
        String callback(Started flow,Fixture fixture,int expected)throws Exception{
            String code=UUID.randomUUID().toString();fixture.challenge=flow.parameters().get("code_challenge");fixture.nonce=flow.parameters().get("nonce");CODES.put(code,fixture);
            var response=call("GET","/api/v1/auth/oauth/"+flow.provider()+"/callback?state="+flow.state()+"&code="+code,null,false,expected);
            if(expected!=303)return null;
            String location=response.headers().firstValue("location").orElseThrow();
            assertThat(location).startsWith("http://localhost:3000/oauth/callback#code=").doesNotContain("accessToken","refresh", "ephemeral-provider");
            return location.substring(location.indexOf("#code=")+6);
        }
        JsonNode exchange(String code,int status)throws Exception{
            var response=call("POST","/api/v1/auth/oauth/exchange",Map.of("code",code),false,status);
            if(status!=200)return null;
            var body=json.readTree(response.body());
            if(body.has("accessToken")){jwt=body.get("accessToken").asString();user=UUID.fromString(body.get("user").get("id").asString());
                assertThat(response.headers().firstValue("set-cookie").orElseThrow()).contains("HttpOnly","SameSite=Strict");}
            return body;
        }
        JsonNode login(Fixture fixture)throws Exception{return exchange(callback(start(fixture.provider),fixture),200);}
        void credential()throws Exception{
            String email="credential-"+UUID.randomUUID()+"@example.test";
            call("POST","/api/v1/auth/register",Map.of("name","Local","email",email,"password",PASSWORD),false,201);
            var b=json.readTree(call("POST","/api/v1/auth/login",Map.of("email",email,"password",PASSWORD),false,200).body());
            jwt=b.get("accessToken").asString();user=UUID.fromString(b.get("user").get("id").asString());
        }
        String passwordProof()throws Exception{
            return json.readTree(call("POST","/api/v1/auth/oauth/reauthenticate",Map.of("password",PASSWORD),true,200).body()).get("reauthenticationToken").asString();
        }
        Started link(String provider,String proof)throws Exception{
            var b=json.readTree(call("POST","/api/v1/auth/oauth/"+provider+"/link",Map.of("reauthenticationToken",proof),true,200).body());
            return started(provider,b.get("authorizationUrl").asString());
        }
        String providerProof(Fixture fixture)throws Exception{
            var b=json.readTree(call("POST","/api/v1/auth/oauth/"+fixture.provider+"/reauthenticate",null,true,200).body());
            var flow=started(fixture.provider,b.get("authorizationUrl").asString());
            return exchange(callback(flow,fixture),200).get("reauthenticationToken").asString();
        }
        JsonNode list()throws Exception{return json.readTree(call("GET","/api/v1/auth/oauth/accounts",null,true,200).body());}
        @Override public void close(){client.close();}
        @Override public String toString(){return "Browser[redacted]";}
    }
    static Started started(String provider,String url){
        Map<String,String> p=query(URI.create(url).getRawQuery());
        assertThat(p.get("code_challenge_method")).isEqualTo("S256");assertThat(p.get("code_challenge")).hasSize(43);
        assertThat(p.get("redirect_uri")).isEqualTo("http://localhost:8081/api/v1/auth/oauth/"+provider+"/callback");
        assertThat(p.get("scope").split(" ")).containsExactlyInAnyOrder(provider.equals("google")?new String[]{"openid","email","profile"}:new String[]{"read:user","user:email"});
        return new Started(provider,p.get("state"),p);
    }
    @BeforeEach void clearDisposableRedis(){try(var connection=redis.getConnectionFactory().getConnection()){connection.serverCommands().flushDb();}TOKEN_CALLS.set(0);}

    @Test void googleLoginValidatesSignedOidcAndCreatesSessionWithoutStoringProviderTokens()throws Exception{
        try(var browser=new Browser()){
            var identity=new Fixture("google");var body=browser.login(identity);
            assertThat(body.get("user").get("emailVerified").asBoolean()).isTrue();
            assertThat(jdbc.queryForObject("SELECT account_id FROM accounts WHERE user_id=?",String.class,browser.user)).isEqualTo(identity.subject);
            assertThat(jdbc.queryForObject("SELECT count(*) FROM accounts WHERE user_id=? AND access_token IS NULL AND refresh_token IS NULL AND id_token IS NULL",Integer.class,browser.user)).isEqualTo(1);
            assertThat(jdbc.queryForObject("SELECT count(*) FROM sessions WHERE user_id=? AND revoked_at IS NULL",Integer.class,browser.user)).isEqualTo(1);
        }
    }
    @Test void githubLoginUsesImmutableIdAndAuthenticatedVerifiedPrimaryEmail()throws Exception{
        try(var browser=new Browser()){
            var identity=new Fixture("github");browser.login(identity);UUID first=browser.user;
            identity.name="Changed username";identity.email="new-email@example.test";browser.login(identity);
            assertThat(browser.user).isEqualTo(first);
            assertThat(jdbc.queryForObject("SELECT count(*) FROM users WHERE id=?",Integer.class,first)).isEqualTo(1);
            assertThat(jdbc.queryForObject("SELECT count(*) FROM sessions WHERE user_id=?",Integer.class,first)).isEqualTo(2);
        }
    }
    @Test void googleThirdPartyEmailRequiresOpsPilotVerification()throws Exception{
        try(var browser=new Browser()){
            var f=new Fixture("google");f.email="untrusted-"+UUID.randomUUID()+"@example.test";
            var body=browser.login(f);assertThat(body.get("user").get("emailVerified").asBoolean()).isFalse();
            assertThat(jdbc.queryForObject("SELECT count(*) FROM verifications WHERE identifier=? AND type='EMAIL_VERIFICATION'",Integer.class,browser.user.toString())).isEqualTo(1);
        }
    }
    @Test void googleHostedDomainAssuranceMustMatchEmailDomain()throws Exception{
        for(boolean matches:List.of(true,false))try(var browser=new Browser()){
            var f=new Fixture("google");f.email="workspace-"+UUID.randomUUID()+"@workspace.example";
            f.hostedDomain=matches?"workspace.example":"other.example";
            assertThat(browser.login(f).get("user").get("emailVerified").asBoolean()).isEqualTo(matches);
        }
    }
    @Test void neverMergesUsersByMatchingEmail()throws Exception{
        try(var browser=new Browser()){
            browser.credential();String email=jdbc.queryForObject("SELECT email FROM users WHERE id=?",String.class,browser.user);
            var f=new Fixture("google");f.email=email;String code=browser.callback(browser.start("google"),f);browser.exchange(code,409);
            assertThat(jdbc.queryForObject("SELECT count(*) FROM accounts WHERE user_id=?",Integer.class,browser.user)).isEqualTo(1);
        }
    }
    @Test void missingUnverifiedAndNonPrimaryEmailsAreRejected()throws Exception{
        for(String provider:List.of("google","github"))try(var browser=new Browser()){
            var f=new Fixture(provider);f.verified=false;browser.callback(browser.start(provider),f,400);
            f=new Fixture(provider);f.email="";browser.callback(browser.start(provider),f,400);
            if(provider.equals("github")){f=new Fixture(provider);f.primary=false;browser.callback(browser.start(provider),f,400);}
        }
    }
    @Test void rejectsInvalidNonceSignatureIssuerAudienceAndExpiry()throws Exception{
        for(String invalid:List.of("nonce","signature","issuer","audience","expiry"))try(var browser=new Browser()){
            var f=new Fixture("google");
            switch(invalid){case "nonce"->f.badNonce=true;case "signature"->f.badSignature=true;case "issuer"->f.badIssuer=true;case "audience"->f.badAudience=true;default->f.expired=true;}
            browser.callback(browser.start("google"),f,400);
        }
    }
    @Test void pkceVerifierIsRequiredByMockProvider()throws Exception{
        try(var browser=new Browser()){var f=new Fixture("github");f.badPkce=true;browser.callback(browser.start("github"),f,400);}
    }
    @Test void wrongBrowserAndProviderCannotConsumeState()throws Exception{
        try(var a=new Browser();var b=new Browser()){
            var flow=a.start("google");b.start("google");
            b.call("GET","/api/v1/auth/oauth/google/callback?state="+flow.state()+"&code=bad",null,false,400);
            a.call("GET","/api/v1/auth/oauth/github/callback?state="+flow.state()+"&code=bad",null,false,400);
            a.exchange(a.callback(flow,new Fixture("google")),200);
        }
    }
    @Test void expiredAndReplayedStateOrExchangeCodesFail()throws Exception{
        try(var browser=new Browser()){
            var flow=browser.start("google");expire("opspilot:identity:oauth:state:"+OpaqueTokens.hash(flow.state()));browser.callback(flow,new Fixture("google"),400);
            flow=browser.start("google");String code=browser.callback(flow,new Fixture("google"));
            browser.callback(flow,new Fixture("google"),400);
            expire("opspilot:identity:oauth:exchange:"+OpaqueTokens.hash(code));browser.exchange(code,400);
            code=browser.callback(browser.start("google"),new Fixture("google"));browser.exchange(code,200);browser.exchange(code,400);
        }
    }
    @Test void concurrentCallbacksExchangeProviderCodeOnlyOnce()throws Exception{
        try(var browser=new Browser()){
            var flow=browser.start("google");var fixture=new Fixture("google");fixture.challenge=flow.parameters().get("code_challenge");fixture.nonce=flow.parameters().get("nonce");
            String providerCode=UUID.randomUUID().toString();CODES.put(providerCode,fixture);
            String url="http://127.0.0.1:"+port+"/api/v1/auth/oauth/google/callback?state="+flow.state()+"&code="+providerCode;
            CyclicBarrier start=new CyclicBarrier(2);
            try(var executor=Executors.newFixedThreadPool(2)){
                Callable<Integer> call=()->{start.await();return browser.client.send(HttpRequest.newBuilder(URI.create(url)).GET().build(),HttpResponse.BodyHandlers.discarding()).statusCode();};
                var a=executor.submit(call);var b=executor.submit(call);
                assertThat(new int[]{a.get(15,TimeUnit.SECONDS),b.get(15,TimeUnit.SECONDS)}).containsExactlyInAnyOrder(303,400);
            }
            assertThat(TOKEN_CALLS.get()).isEqualTo(1);
        }
    }
    @Test void exchangeRequiresBrowserAndDoesNotCreateSessionUntilRedeemed()throws Exception{
        try(var a=new Browser();var b=new Browser()){
            var f=new Fixture("github");String code=a.callback(a.start("github"),f);
            assertThat(jdbc.queryForObject("SELECT count(*) FROM users WHERE email=?",Integer.class,f.email)).isZero();
            b.start("github");b.exchange(code,400);a.exchange(code,200);
        }
    }
    @Test void linkedInactiveUserCannotLogin()throws Exception{
        try(var browser=new Browser()){
            var f=new Fixture("google");browser.login(f);jdbc.update("UPDATE users SET is_active=false WHERE id=?",browser.user);
            browser.exchange(browser.callback(browser.start("google"),f),401);
            assertThat(jdbc.queryForObject("SELECT count(*) FROM sessions WHERE user_id=?",Integer.class,browser.user)).isEqualTo(1);
        }
    }
    @Test void passwordReauthenticationLinksAndUnlinksWithoutExposingCredentials()throws Exception{
        try(var browser=new Browser()){
            browser.credential();var f=new Fixture("github");String proof=browser.passwordProof();
            browser.exchange(browser.callback(browser.link("github",proof),f),200);
            var list=browser.list();assertThat(list.size()).isEqualTo(2);assertThat(list.toString()).doesNotContain("passwordHash","accountId","access_token");
            String id=null;for(var account:list)if(account.get("provider").asString().equals("github"))id=account.get("id").asString();
            browser.call("POST","/api/v1/auth/oauth/github/link",Map.of("reauthenticationToken",proof),true,400);
            browser.call("DELETE","/api/v1/auth/oauth/accounts/"+id,Map.of("reauthenticationToken",browser.passwordProof()),true,204);
            browser.call("GET","/api/v1/auth/oauth/accounts",null,true,401);
            assertThat(jdbc.queryForObject("SELECT count(*) FROM accounts WHERE user_id=?",Integer.class,browser.user)).isEqualTo(1);
        }
    }
    @Test void providerReauthenticationSupportsOauthOnlyUsersAndLastMethodProtection()throws Exception{
        try(var browser=new Browser()){
            var f=new Fixture("google");browser.login(f);String proof=browser.providerProof(f);
            String id=browser.list().get(0).get("id").asString();
            browser.call("DELETE","/api/v1/auth/oauth/accounts/"+id,Map.of("reauthenticationToken",proof),true,409);
            proof=browser.providerProof(f);var github=new Fixture("github");
            assertThat(browser.exchange(browser.callback(browser.link("github",proof),github),200).get("status").asString()).isEqualTo("linked");
            assertThat(browser.list().size()).isEqualTo(2);
        }
    }
    @Test void recentProofAndLinkedProviderOwnershipAreMandatory()throws Exception{
        try(var original=new Browser();var attacker=new Browser()){
            var f=new Fixture("google");original.login(f);attacker.credential();
            attacker.call("POST","/api/v1/auth/oauth/reauthenticate",Map.of("password","wrong-password"),true,403);
            attacker.call("POST","/api/v1/auth/oauth/google/link",Map.of("reauthenticationToken",new OpaqueTokens().generate()),true,400);
            attacker.exchange(attacker.callback(attacker.link("google",attacker.passwordProof()),f),409);
            var reauth=json.readTree(attacker.call("POST","/api/v1/auth/oauth/google/reauthenticate",null,true,200).body());
            attacker.exchange(attacker.callback(started("google",reauth.get("authorizationUrl").asString()),f),403);
            assertThat(jdbc.queryForObject("SELECT user_id FROM accounts WHERE provider_id='google' AND account_id=?",UUID.class,f.subject)).isEqualTo(original.user);
        }
    }
    @Test void proofExpiryAndCrossUserUnlinkAreRejected()throws Exception{
        try(var a=new Browser();var b=new Browser()){
            a.credential();b.login(new Fixture("github"));String foreign=b.list().get(0).get("id").asString();
            String proof=a.passwordProof();expire("opspilot:identity:oauth:grant:"+OpaqueTokens.hash(proof));
            a.call("POST","/api/v1/auth/oauth/google/link",Map.of("reauthenticationToken",proof),true,400);
            a.call("DELETE","/api/v1/auth/oauth/accounts/"+foreign,Map.of("reauthenticationToken",a.passwordProof()),true,404);
        }
    }
    @Test void providerCancellationFailureAndOriginProtectionAreSafe()throws Exception{
        try(var browser=new Browser()){
            var flow=browser.start("github");var response=browser.call("GET","/api/v1/auth/oauth/github/callback?state="+flow.state()+"&error=access_denied",null,false,303);
            assertThat(response.headers().firstValue("location").orElseThrow()).isEqualTo("http://localhost:3000/oauth/callback#oauth_error=cancelled");
            var f=new Fixture("github");f.unavailable=true;browser.callback(browser.start("github"),f,503);
            var raw=browser.client.send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:"+port+"/api/v1/auth/oauth/exchange"))
                    .header("Content-Type","application/json").POST(HttpRequest.BodyPublishers.ofString("{}" )).build(),HttpResponse.BodyHandlers.ofString());
            assertThat(raw.statusCode()).isEqualTo(403);
        }
    }
    @Test void redisFailureAndBoundedInitiationLimitsFailClosed()throws Exception{
        try(var browser=new Browser()){
            for(int i=0;i<10;i++)browser.start("github");
            browser.call("GET","/api/v1/auth/oauth/github/authorize",null,false,429);
        }
        doThrow(new RedisConnectionFailureException("Synthetic Redis failure")).when(redis).execute(any(RedisScript.class),anyList(),any(Object[].class));
        try(var browser=new Browser()){browser.call("GET","/api/v1/auth/oauth/google/authorize",null,false,503);}
        finally{reset(redis);}
    }

    @Test void providerAccountWriteFailureRollsBackNewUserAndCreatesNoSession()throws Exception{
        try(var browser=new Browser()){
            var fixture=new Fixture("google");String code=browser.callback(browser.start("google"),fixture);
            doThrow(new IllegalStateException("simulated account failure")).when(accounts).saveAndFlush(any());
            try{browser.exchange(code,500);}finally{reset(accounts);}
            assertThat(jdbc.queryForObject("SELECT count(*) FROM users WHERE email=?",Integer.class,fixture.email)).isZero();
            assertThat(jdbc.queryForObject("SELECT count(*) FROM accounts WHERE account_id=?",Integer.class,fixture.subject)).isZero();
        }
    }
    private void expire(String key)throws Exception{
        assertThat(redis.getExpire(key,TimeUnit.SECONDS)).isPositive();
        redis.expire(key,Duration.ofMillis(1));
        for(int i=0;i<100&&Boolean.TRUE.equals(redis.hasKey(key));i++)Thread.sleep(10);
        assertThat(redis.hasKey(key)).isFalse();
    }

    static Map<String,String> query(String raw){
        Map<String,String> values=new HashMap<>();if(raw!=null)for(String pair:raw.split("&")){String[] p=pair.split("=",2);values.put(URLDecoder.decode(p[0],StandardCharsets.UTF_8),p.length>1?URLDecoder.decode(p[1],StandardCharsets.UTF_8):"");}return values;
    }
    static void provider(HttpExchange exchange){
        try{
            String path=exchange.getRequestURI().getPath();
            if(path.equals("/jwks")){respond(exchange,200,new JWKSet(KEY.toPublicJWK()).toString());return;}
            if(path.startsWith("/token/")){
                TOKEN_CALLS.incrementAndGet();var form=query(new String(exchange.getRequestBody().readAllBytes(),StandardCharsets.UTF_8));
                Fixture f=CODES.remove(form.get("code"));
                if(f==null){respond(exchange,400,"{\"error\":\"invalid_grant\"}");return;}
                if(f.unavailable){respond(exchange,503,"{\"error\":\"server_error\"}");return;}
                String verifier=form.get("code_verifier");
                String actual=verifier==null?"":Base64.getUrlEncoder().withoutPadding().encodeToString(java.util.HexFormat.of().parseHex(OpaqueTokens.hash(verifier)));
                if(f.badPkce||!actual.equals(f.challenge)||!form.getOrDefault("client_id","").equals("mock-"+f.provider)
                        ||!form.getOrDefault("client_secret","").equals("synthetic-test-secret")
                        ||!form.getOrDefault("redirect_uri","").equals("http://localhost:8081/api/v1/auth/oauth/"+f.provider+"/callback")){
                    respond(exchange,400,"{\"error\":\"invalid_grant\"}");return;
                }
                String access="ephemeral-provider-"+UUID.randomUUID();ACCESS.put(access,f);
                Map<String,Object> payload=new HashMap<>(Map.of("access_token",access,"token_type","Bearer","expires_in",300));
                if(f.provider.equals("google")){
                    var claims=new JWTClaimsSet.Builder().subject(f.subject).issuer(f.badIssuer?"https://invalid.example":base()+"/issuer")
                            .audience(f.badAudience?"wrong-client":"mock-google").issueTime(Date.from(Instant.now().minusSeconds(f.expired?7200:0)))
                            .expirationTime(Date.from(Instant.now().plusSeconds(f.expired?-3600:300)))
                            .claim("hd",f.hostedDomain).claim("nonce",f.badNonce?"wrong-nonce":f.nonce).claim("email",f.email).claim("email_verified",f.verified).claim("name",f.name).build();
                    var jwt=new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.RS256).keyID(KEY.getKeyID()).build(),claims);
                    jwt.sign(new RSASSASigner(f.badSignature?new RSAKeyGenerator(2048).generate():KEY));payload.put("id_token",jwt.serialize());
                }
                respond(exchange,200,JSON.writeValueAsString(payload));return;
            }
            Fixture f=ACCESS.get(exchange.getRequestHeaders().getFirst("Authorization")==null?"":exchange.getRequestHeaders().getFirst("Authorization").replace("Bearer ",""));
            if(f==null){respond(exchange,401,"{}");return;}
            if(path.equals("/user")){respond(exchange,200,JSON.writeValueAsString(Map.of("id",Long.parseLong(f.subject),"login","mutable-username","name",f.name)));return;}
            if(path.equals("/emails")){respond(exchange,200,JSON.writeValueAsString(List.of(Map.of("email",f.email,"verified",f.verified,"primary",f.primary))));return;}
            respond(exchange,404,"{}");
        }catch(Exception failure){try{respond(exchange,500,"{}");}catch(Exception ignored){}}
    }
    static void respond(HttpExchange exchange,int code,String body)throws Exception{
        byte[] bytes=body.getBytes(StandardCharsets.UTF_8);exchange.getResponseHeaders().set("Content-Type","application/json");exchange.sendResponseHeaders(code,bytes.length);exchange.getResponseBody().write(bytes);exchange.close();
    }
}
