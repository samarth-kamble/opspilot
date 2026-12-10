package com.opspilot.identity.auth.token;

import java.time.Duration;
import java.util.UUID;
import com.opspilot.identity.auth.dto.*;
import com.opspilot.identity.auth.service.LoginResult;
import com.opspilot.identity.config.AuthProperties;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.mock.env.MockEnvironment;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.*;

class AuthenticationTokenTests {
    private final AuthProperties properties = new AuthProperties("https://identity.example", "opspilot-api",
            new ByteArrayResource(new byte[0]), new ByteArrayResource(new byte[0]),
            Duration.ofMinutes(15), Duration.ofDays(7), 10, 100, Duration.ofMinutes(15));

    @Test
    void refreshCookiesAreSecureUnlessLocalDevelopmentIsExplicit() {
        MockEnvironment environment = new MockEnvironment();
        RefreshCookies cookies = new RefreshCookies(properties, environment);
        assertThat(cookies.create("synthetic-cookie-value").isSecure()).isTrue();
        environment.setActiveProfiles("production");
        assertThat(cookies.create("synthetic-cookie-value").isSecure()).isTrue();
        environment.setActiveProfiles("local-dev");
        var local = cookies.create("synthetic-cookie-value");
        assertThat(local.isSecure()).isFalse();
        assertThat(local.isHttpOnly()).isTrue();
        assertThat(local.getSameSite()).isEqualTo("Strict");
        assertThat(local.getPath()).isEqualTo("/api/v1/auth");
    }

    @Test
    void opaqueTokensHave256BitsAndUseStandardSha256Hashing() {
        OpaqueTokens tokens = new OpaqueTokens();
        String first = tokens.generate(), second = tokens.generate();
        assertThat(first).isNotEqualTo(second);
        assertThat(java.util.Base64.getUrlDecoder().decode(first)).hasSize(32);
        assertThat(OpaqueTokens.hash("abc")).isEqualTo("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad");
    }

    @Test
    void secretBearingDtosRedactDiagnosticOutputAndHideRefreshTokenJson() {
        var request = new LoginRequest("  USER@EXAMPLE.COM ", "synthetic-password");
        var response = new LoginResponse("synthetic-access-token", "Bearer", 900,
                new RegisterResponse(UUID.randomUUID(), "Test", request.email(), false));
        var result = new LoginResult(response, "synthetic-refresh-token");
        assertThat(request.email()).isEqualTo("user@example.com");
        assertThat(request.toString()).doesNotContain(request.password());
        assertThat(response.toString()).doesNotContain(response.accessToken());
        assertThat(result.toString()).doesNotContain(result.refreshToken(), response.accessToken());
        var json = JsonMapper.builder().build();
        assertThat(json.writeValueAsString(request)).doesNotContain(request.password(), "password");
        assertThat(json.writeValueAsString(result)).doesNotContain(result.refreshToken(), "refreshToken");
    }

    @Test
    void zeroAuthenticationDurationsCannotDisableExpiryOrRateLimits() {
        assertThatThrownBy(() -> new AuthProperties(properties.issuer(), properties.audience(),
                properties.privateKey(), properties.publicKey(), Duration.ZERO, properties.refreshTtl(),
                10, 100, properties.rateWindow())).isInstanceOf(IllegalArgumentException.class);
    }
}
