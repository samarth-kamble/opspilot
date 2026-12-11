package com.opspilot.identity.auth.oauth;

import java.time.*;
import java.util.UUID;
import com.opspilot.identity.auth.token.OpaqueTokens;
import com.opspilot.identity.config.OAuthProperties;
import org.springframework.stereotype.Service;

@Service
public class OAuthFlow {
    private final OAuthStore store;
    private final OAuthProviderClient providers;
    private final OpaqueTokens tokens;
    private final OAuthProperties properties;
    private final Clock clock;
    public OAuthFlow(OAuthStore store,OAuthProviderClient providers,OpaqueTokens tokens,OAuthProperties properties,Clock clock){
        this.store=store;this.providers=providers;this.tokens=tokens;this.properties=properties;this.clock=clock;
    }
    public String start(String provider,String mode,String browser,UUID user,UUID family,Instant until){
        providers.provider(provider);
        var state=new OAuthData.State(provider,mode,tokens.generate(),tokens.generate(),user,family,until);
        String token=store.put("state",provider,browser,state,properties.stateSeconds());
        return providers.request(state,token).getAuthorizationRequestUri();
    }
    public String callback(String provider,String browser,String stateToken,String code,String error,String issuer){
        var config=providers.provider(provider);
        var state=store.take("state",provider,browser,stateToken,OAuthData.State.class);
        if(!provider.equals(state.provider())|| (issuer!=null&&!issuer.equals(config.issuer())))throw OAuthFailure.invalid();
        if(error!=null) return properties.frontendUrl()+"#oauth_error=cancelled";
        if(code==null||code.isBlank()||code.length()>4096)throw OAuthFailure.invalid();
        if(state.mode().equals("LINK")&&(state.recentUntil()==null||!state.recentUntil().isAfter(clock.instant())))throw OAuthFailure.forbidden();
        var identity=providers.resolve(state,stateToken,code);
        String exchange=store.put("exchange","exchange",browser,new OAuthData.Exchange(new OAuthData.State(state.provider(),state.mode(),null,null,state.user(),state.family(),state.recentUntil()),identity),properties.exchangeSeconds());
        return properties.frontendUrl()+"#code="+exchange;
    }
}
