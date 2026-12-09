package com.opspilot.identity.account.entity;

import com.opspilot.identity.common.entity.PersistentEntity;
import com.opspilot.identity.account.enums.Provider;

import java.time.Instant;
import java.util.UUID;
import jakarta.persistence.*;

@Entity
@Table(name = "accounts")
public class Account extends PersistentEntity {
    @Column(name = "user_id", nullable = false)
    private UUID userId;

    @Column(name = "account_id", nullable = false, length = 255)
    private String accountId;

    @Column(name = "provider_id", nullable = false, length = 50)
    private Provider provider;

    @Column(name = "password_hash", nullable = true, length = 255)
    private String passwordHash;

    @Column(name = "access_token", nullable = true, columnDefinition = "text")
    private String accessToken;

    @Column(name = "refresh_token", nullable = true, columnDefinition = "text")
    private String refreshToken;

    @Column(name = "id_token", nullable = true, columnDefinition = "text")
    private String idToken;

    @Column(name = "access_token_expires_at", nullable = true)
    private Instant accessTokenExpiresAt;

    @Column(name = "refresh_token_expires_at", nullable = true)
    private Instant refreshTokenExpiresAt;

    @Column(name = "scope", nullable = true, columnDefinition = "text")
    private String scope;

    public Account() {}

    public UUID getUserId() { return userId; }
    public void setUserId(UUID userId) { this.userId = userId; }
    public String getAccountId() { return accountId; }
    public void setAccountId(String accountId) { this.accountId = accountId; }
    public Provider getProvider() { return provider; }
    public void setProvider(Provider provider) { this.provider = provider; }
    public String getPasswordHash() { return passwordHash; }
    public void setPasswordHash(String passwordHash) { this.passwordHash = passwordHash; }
    public Instant getAccessTokenExpiresAt() { return accessTokenExpiresAt; }
    public void setAccessTokenExpiresAt(Instant accessTokenExpiresAt) { this.accessTokenExpiresAt = accessTokenExpiresAt; }
    public Instant getRefreshTokenExpiresAt() { return refreshTokenExpiresAt; }
    public void setRefreshTokenExpiresAt(Instant refreshTokenExpiresAt) { this.refreshTokenExpiresAt = refreshTokenExpiresAt; }
    public String getScope() { return scope; }
    public void setScope(String scope) { this.scope = scope; }
}
