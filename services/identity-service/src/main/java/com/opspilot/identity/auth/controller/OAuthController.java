package com.opspilot.identity.auth.controller;

import java.net.*;
import java.util.*;
import jakarta.servlet.http.*;
import jakarta.validation.Valid;
import com.opspilot.identity.auth.oauth.*;
import com.opspilot.identity.auth.token.*;
import com.opspilot.identity.config.OAuthProperties;
import org.springframework.http.*;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/auth/oauth")
public class OAuthController {
    private final OAuthFlow flow;
    private final OAuthStore store;
    private final OAuthBrowser browsers;
    private final OpaqueTokens tokens;
    private final OAuthAccountService accounts;
    private final RefreshCookies cookies;
    private final OAuthProperties properties;
    private final OAuthProviderClient providers;
    public OAuthController(OAuthFlow flow,OAuthStore store,OAuthBrowser browsers,OpaqueTokens tokens,
            OAuthAccountService accounts,RefreshCookies cookies,OAuthProperties properties,OAuthProviderClient providers){
        this.flow=flow;this.store=store;this.browsers=browsers;this.tokens=tokens;this.accounts=accounts;
        this.cookies=cookies;this.properties=properties;this.providers=providers;
    }
    @GetMapping("/{provider}/authorize")
    public ResponseEntity<Void> authorize(@PathVariable String provider,HttpServletRequest request){
        String browser=browserOrNew(request);store.limit("initiate",browser,request.getRemoteAddr());
        String url=flow.start(provider,"LOGIN",browser,null,null,null);
        return ResponseEntity.status(302).location(URI.create(url)).header(HttpHeaders.SET_COOKIE,browsers.cookie(browser).toString()).build();
    }
    @GetMapping("/{provider}/callback")
    public ResponseEntity<Void> callback(@PathVariable String provider,@RequestParam String state,
            @RequestParam(required=false) String code,@RequestParam(required=false) String error,
            @RequestParam(required=false) String iss,HttpServletRequest request){
        String browser=requiredBrowser(request);store.limit("callback",browser,request.getRemoteAddr());
        for(String key:List.of("state","code","error","iss"))if(request.getParameterValues(key)!=null&&request.getParameterValues(key).length!=1)throw OAuthFailure.invalid();
        if((code==null)==(error==null))throw OAuthFailure.invalid();
        String target=flow.callback(provider,browser,state,code,error,iss);
        return ResponseEntity.status(303).location(URI.create(target)).header("Referrer-Policy","no-referrer").build();
    }
    @PostMapping("/exchange")
    public ResponseEntity<Object> exchange(@Valid @RequestBody OAuthDtos.Code body,HttpServletRequest request)throws Exception{
        String browser=requiredBrowser(request);store.limit("exchange",browser,request.getRemoteAddr());
        var data=store.take("exchange","exchange",browser,body.code(),OAuthData.Exchange.class);providers.provider(data.state().provider());
        OAuthAccountService.Completion result;
        try { result=accounts.complete(data,InetAddress.getByName(request.getRemoteAddr()),request.getHeader("User-Agent"),store,browser); }
        catch(org.springframework.dao.DataIntegrityViolationException failure) {
            for(Throwable cause=failure;cause!=null;cause=cause.getCause())
                if(cause instanceof org.hibernate.exception.ConstraintViolationException constraint
                        && Set.of("users_email_key","users_email_case_insensitive","accounts_provider_account_unique")
                            .contains(Objects.toString(constraint.getConstraintName(),"")))throw OAuthFailure.conflict();
            throw failure;
        }
        var response=ResponseEntity.ok().cacheControl(CacheControl.noStore());
        if(result.refresh()!=null)response.header(HttpHeaders.SET_COOKIE,cookies.create(result.refresh()).toString());
        return response.body(result.response());
    }
    @PostMapping("/reauthenticate")
    public ResponseEntity<OAuthDtos.Proof> passwordReauthenticate(@AuthenticationPrincipal Jwt jwt,
            @Valid @RequestBody OAuthDtos.Password body,HttpServletRequest request){
        String browser=browserOrNew(request);store.limit("reauth",browser,request.getRemoteAddr());
        var grant=accounts.passwordProof(user(jwt),sid(jwt),body.password());
        String proof=store.put("grant","grant",browser,grant,properties.reauthSeconds());
        return ResponseEntity.ok().header(HttpHeaders.SET_COOKIE,browsers.cookie(browser).toString())
                .body(new OAuthDtos.Proof(proof,properties.reauthSeconds()));
    }
    @PostMapping("/{provider}/reauthenticate")
    public ResponseEntity<OAuthDtos.Authorization> providerReauthenticate(@PathVariable String provider,
            @AuthenticationPrincipal Jwt jwt,HttpServletRequest request){
        String browser=browserOrNew(request);store.limit("reauth",browser,request.getRemoteAddr());
        // Require a valid active logical session again when the exchange is redeemed.
        String url=flow.start(provider,"REAUTH",browser,user(jwt),accounts.currentFamily(user(jwt),sid(jwt)),null);
        return ResponseEntity.ok().header(HttpHeaders.SET_COOKIE,browsers.cookie(browser).toString()).body(new OAuthDtos.Authorization(url));
    }
    @PostMapping("/{provider}/link")
    public ResponseEntity<OAuthDtos.Authorization> link(@PathVariable String provider,@AuthenticationPrincipal Jwt jwt,
            @Valid @RequestBody OAuthDtos.Recent body,HttpServletRequest request){
        providers.provider(provider);String browser=requiredBrowser(request);store.limit("initiate",browser,request.getRemoteAddr());
        var proof=store.take("grant","grant",browser,body.reauthenticationToken(),OAuthData.Grant.class);
        accounts.validateGrant(user(jwt),sid(jwt),proof);
        return ResponseEntity.ok().body(new OAuthDtos.Authorization(flow.start(provider,"LINK",browser,proof.user(),proof.family(),proof.until())));
    }
    @GetMapping("/accounts")
    public List<OAuthAccountService.AccountView> list(@AuthenticationPrincipal Jwt jwt){return accounts.list(user(jwt));}
    @DeleteMapping("/accounts/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void unlink(@AuthenticationPrincipal Jwt jwt,@PathVariable UUID id,@Valid @RequestBody OAuthDtos.Recent body,HttpServletRequest request){
        String browser=requiredBrowser(request);store.limit("unlink",browser,request.getRemoteAddr());
        var proof=store.take("grant","grant",browser,body.reauthenticationToken(),OAuthData.Grant.class);
        accounts.unlink(user(jwt),sid(jwt),id,proof);
    }
    private String browserOrNew(HttpServletRequest request){String browser=browsers.read(request);return browser==null?tokens.generate():browser;}
    private String requiredBrowser(HttpServletRequest request){String browser=browsers.read(request);if(browser==null)throw OAuthFailure.invalid();return browser;}
    private UUID user(Jwt jwt){return UUID.fromString(jwt.getSubject());}
    private UUID sid(Jwt jwt){return UUID.fromString(jwt.getClaimAsString("sid"));}
}
