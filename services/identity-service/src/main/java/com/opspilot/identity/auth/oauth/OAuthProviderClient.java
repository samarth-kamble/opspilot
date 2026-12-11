package com.opspilot.identity.auth.oauth;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.*;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import com.opspilot.identity.config.OAuthProperties;
import com.opspilot.identity.verification.dto.EmailRequest;
import jakarta.validation.Validator;
import org.springframework.http.*;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.http.converter.FormHttpMessageConverter;
import org.springframework.security.oauth2.client.endpoint.*;
import org.springframework.security.oauth2.client.http.OAuth2ErrorResponseErrorHandler;
import org.springframework.security.oauth2.client.registration.ClientRegistration;
import org.springframework.security.oauth2.core.*;
import org.springframework.security.oauth2.core.endpoint.*;
import org.springframework.security.oauth2.core.http.converter.OAuth2AccessTokenResponseHttpMessageConverter;
import org.springframework.security.oauth2.jose.jws.SignatureAlgorithm;
import org.springframework.security.oauth2.jwt.*;
import org.springframework.stereotype.Component;
import org.springframework.web.client.*;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@Component
public class OAuthProviderClient {
    private final OAuthProperties properties;
    private final Validator validator;
    private final JsonMapper json;
    private final Clock clock;
    private final RestClient http;
    private final RestTemplate jwkHttp;
    private final RestClientAuthorizationCodeTokenResponseClient tokens;
    private final Map<String, JwtDecoder> decoders = new ConcurrentHashMap<>();
    public OAuthProviderClient(OAuthProperties properties, Validator validator, JsonMapper json, Clock clock) {
        this.properties=properties;this.validator=validator;this.json=json;this.clock=clock;
        var factory=new SimpleClientHttpRequestFactory() {
            @Override protected void prepareConnection(java.net.HttpURLConnection connection,String method)throws java.io.IOException {
                super.prepareConnection(connection,method);connection.setInstanceFollowRedirects(false);
            }
        };factory.setConnectTimeout(3000);factory.setReadTimeout(5000);
        http=RestClient.builder().requestFactory(factory).build();jwkHttp=new RestTemplate(factory);
        tokens=new RestClientAuthorizationCodeTokenResponseClient();
        tokens.setRestClient(RestClient.builder().requestFactory(factory).messageConverters(converters -> {
            converters.clear();converters.add(new FormHttpMessageConverter());converters.add(new OAuth2AccessTokenResponseHttpMessageConverter());
        }).defaultStatusHandler(new OAuth2ErrorResponseErrorHandler()).build());
    }
    public OAuthProperties.ProviderSettings provider(String name) {
        var value=properties.providers().get(name);
        if(value==null||!value.enabled())throw new OAuthFailure(HttpStatus.NOT_FOUND,"OAuth provider is disabled or unknown.");
        return value;
    }
    public ClientRegistration registration(String name) {
        var value=provider(name);
        return ClientRegistration.withRegistrationId(name).clientId(value.clientId()).clientSecret(value.clientSecret())
                .clientAuthenticationMethod(ClientAuthenticationMethod.CLIENT_SECRET_POST)
                .authorizationGrantType(AuthorizationGrantType.AUTHORIZATION_CODE).redirectUri(value.callbackUrl().toString())
                .authorizationUri(value.authorizationUri().toString()).tokenUri(value.tokenUri().toString())
                .scope(name.equals("google")?List.of("openid","email","profile"):List.of("read:user","user:email"))
                .build();
    }
    public OAuth2AuthorizationRequest request(OAuthData.State state, String stateToken) {
        var registration=registration(state.provider());
        String challenge=Base64.getUrlEncoder().withoutPadding().encodeToString(java.util.HexFormat.of().parseHex(
                com.opspilot.identity.auth.token.OpaqueTokens.hash(state.verifier())));
        return OAuth2AuthorizationRequest.authorizationCode().authorizationUri(registration.getProviderDetails().getAuthorizationUri())
                .clientId(registration.getClientId()).redirectUri(registration.getRedirectUri()).scopes(registration.getScopes())
                .state(stateToken).attributes(values->values.put(PkceParameterNames.CODE_VERIFIER,state.verifier()))
                .additionalParameters(values->{values.put("code_challenge",challenge);values.put("code_challenge_method","S256");
                    if(state.provider().equals("google")){values.put("nonce",state.nonce());values.put("prompt","select_account");}
                }).build();
    }
    public OAuthData.Identity resolve(OAuthData.State state, String stateToken, String code) {
        try {
            var registration=registration(state.provider());
            var response=OAuth2AuthorizationResponse.success(code).state(stateToken).redirectUri(registration.getRedirectUri()).build();
            var token=tokens.getTokenResponse(new OAuth2AuthorizationCodeGrantRequest(registration,
                    new OAuth2AuthorizationExchange(request(state,stateToken),response)));
            if(state.provider().equals("google")) {
                Object raw=token.getAdditionalParameters().get("id_token");
                if(!(raw instanceof String idToken))throw OAuthFailure.invalid();
                Jwt jwt=decoders.computeIfAbsent("google",ignored->googleDecoder()).decode(idToken);
                if(!constantEquals(state.nonce(),jwt.getClaimAsString("nonce"))||!Boolean.TRUE.equals(jwt.getClaims().get("email_verified")))
                    throw OAuthFailure.invalid();
                String email=checkedEmail(jwt.getClaimAsString("email"));String hd=jwt.getClaimAsString("hd");
                String domain=email.substring(email.lastIndexOf('@')+1);
                boolean authoritative=domain.equals("gmail.com") || (hd!=null && !hd.isBlank() && domain.equalsIgnoreCase(hd));
                return identity("google",jwt.getSubject(),email,jwt.getClaimAsString("name"),authoritative);
            }
            String access=token.getAccessToken().getTokenValue();
            var config=provider("github");
            JsonNode user=json.readTree(http.get().uri(config.userUri()).headers(h->{h.setBearerAuth(access);h.setAccept(List.of(MediaType.APPLICATION_JSON));
                h.set("X-GitHub-Api-Version","2022-11-28");}).retrieve().body(String.class));
            if(!user.path("id").isIntegralNumber()||user.path("id").asLong()<=0)throw OAuthFailure.invalid();
            JsonNode emails=json.readTree(http.get().uri(config.emailsUri()).headers(h->{h.setBearerAuth(access);h.setAccept(List.of(MediaType.APPLICATION_JSON));
                h.set("X-GitHub-Api-Version","2022-11-28");}).retrieve().body(String.class));
            String email=null;
            if(emails.isArray())for(JsonNode candidate:emails)if(candidate.path("primary").asBoolean()&&candidate.path("verified").asBoolean()){
                if(email!=null)throw OAuthFailure.invalid();email=checkedEmail(candidate.path("email").asString());
            }
            if(email==null)throw OAuthFailure.invalid();
            String name=user.path("name").isString()?user.path("name").asString():"OpsPilot user";
            return identity("github",Long.toString(user.path("id").asLong()),email,name,true);
        } catch (OAuthFailure failure) { throw failure; }
        catch (OAuth2AuthorizationException failure) {
            if(Set.of("invalid_grant","invalid_request","access_denied","invalid_scope").contains(failure.getError().getErrorCode()))
                throw OAuthFailure.invalid();
            throw new OAuthFailure(HttpStatus.SERVICE_UNAVAILABLE,"OAuth provider authentication is unavailable.");
        }
        catch (JwtException failure) { throw OAuthFailure.invalid(); }
        catch (Exception failure) { throw new OAuthFailure(HttpStatus.SERVICE_UNAVAILABLE,"OAuth provider authentication is unavailable."); }
    }
    private JwtDecoder googleDecoder() {
        var config=provider("google");
        var decoder=NimbusJwtDecoder.withJwkSetUri(config.jwksUri().toString()).jwsAlgorithm(SignatureAlgorithm.RS256).restOperations(jwkHttp).build();
        OAuth2TokenValidator<Jwt> claims=jwt->{
            try {
                var audiences=jwt.getAudience();String azp=jwt.getClaimAsString("azp");
                if(!audiences.contains(config.clientId()) || ((audiences.size()>1 || azp!=null)&&!config.clientId().equals(azp))
                        ||jwt.getIssuedAt()==null||jwt.getExpiresAt()==null||!jwt.getExpiresAt().isAfter(jwt.getIssuedAt())
                        ||jwt.getIssuedAt().isAfter(clock.instant().plusSeconds(30)))throw new IllegalArgumentException();
                return OAuth2TokenValidatorResult.success();
            }catch(RuntimeException invalid){return OAuth2TokenValidatorResult.failure(new OAuth2Error("invalid_token"));}
        };
        var timestamps=new JwtTimestampValidator(Duration.ofSeconds(30));timestamps.setClock(clock);
        decoder.setJwtValidator(new DelegatingOAuth2TokenValidator<>(timestamps,new JwtIssuerValidator(config.issuer()),claims));
        return decoder;
    }
    private OAuthData.Identity identity(String provider,String subject,String email,String name,boolean verified) {
        if(subject==null||subject.isBlank()||subject.length()>255)throw OAuthFailure.invalid();
        String display=name==null||name.isBlank()?"OpsPilot user":name.strip();
        display=display.codePoints().filter(c->!Character.isISOControl(c)).limit(150)
                .collect(StringBuilder::new,StringBuilder::appendCodePoint,StringBuilder::append).toString();
        if(display.isBlank())display="OpsPilot user";
        return new OAuthData.Identity(provider,subject,email,display,verified);
    }
    private String checkedEmail(String email) {
        var request=new EmailRequest(email);
        if(!validator.validate(request).isEmpty())throw OAuthFailure.invalid();return request.email();
    }
    private boolean constantEquals(String first,String second) {
        return second!=null && MessageDigest.isEqual(first.getBytes(StandardCharsets.UTF_8),second.getBytes(StandardCharsets.UTF_8));
    }
}
