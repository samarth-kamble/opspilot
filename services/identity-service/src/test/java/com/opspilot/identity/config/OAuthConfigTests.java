package com.opspilot.identity.config;

import java.net.URI;
import java.util.Map;
import com.opspilot.identity.auth.oauth.*;
import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;

import static org.assertj.core.api.Assertions.*;

class OAuthConfigTests {
    private OAuthProperties settings(boolean enabled){
        var p=new OAuthProperties.ProviderSettings(enabled,"","",URI.create("http://localhost:8081/api/v1/auth/oauth/google/callback"),null,null,null,null,null,null);
        return new OAuthProperties(URI.create("http://localhost:3000/oauth/callback"),300,60,300,30,100,Map.of("google",p,"github",p));
    }
    @Test void disabledProvidersNeedNoCredentialsAndMakeNoDiscoveryCalls()throws Exception{
        new OAuthConfig().oauthConfigurationPolicy(settings(false),new MockEnvironment()).afterPropertiesSet();
        assertThatThrownBy(()->new OAuthConfig().oauthConfigurationPolicy(settings(true),new MockEnvironment()).afterPropertiesSet())
                .isInstanceOf(IllegalArgumentException.class);
    }
    @Test void browserBindingCookieUsesHostPrefixAndCrossSiteCallbackSafeLaxPolicy(){
        var prod=new OAuthBrowser(new MockEnvironment()).cookie("synthetic-cookie");
        assertThat(prod.getName()).isEqualTo("__Host-opspilot_oauth");assertThat(prod.isSecure()).isTrue();
        assertThat(prod.isHttpOnly()).isTrue();assertThat(prod.getPath()).isEqualTo("/");assertThat(prod.getSameSite()).isEqualTo("Lax");
        var env=new MockEnvironment();env.setActiveProfiles("local-dev");
        assertThat(new OAuthBrowser(env).cookie("synthetic-cookie").isSecure()).isFalse();
    }
    @Test void requestDiagnosticsAndProviderSettingsNeverRevealSecrets(){
        assertThat(new OAuthDtos.Password("synthetic-password").toString()).doesNotContain("synthetic-password");
        assertThat(new OAuthDtos.Recent("synthetic-proof").toString()).doesNotContain("synthetic-proof");
        assertThat(new OAuthDtos.Code("synthetic-code").toString()).doesNotContain("synthetic-code");
        assertThat(new OAuthDtos.Proof("synthetic-proof",300).toString()).doesNotContain("synthetic-proof");
        assertThat(settings(false).toString()).isEqualTo("OAuthProperties[redacted]");
    }
}
