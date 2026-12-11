package com.opspilot.identity.auth.oauth;

import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.constraints.*;

public final class OAuthDtos {
    private OAuthDtos() {}
    public record Code(@JsonProperty(access=JsonProperty.Access.WRITE_ONLY) @NotBlank @Pattern(regexp="[A-Za-z0-9_-]{43}") String code) {
        @Override public String toString(){return "OAuthCode[redacted]";}
    }
    public record Password(@JsonProperty(access=JsonProperty.Access.WRITE_ONLY) @NotBlank @Size(max=200) String password) {
        @Override public String toString(){return "OAuthPassword[redacted]";}
    }
    public record Recent(@JsonProperty(access=JsonProperty.Access.WRITE_ONLY) @NotBlank @Pattern(regexp="[A-Za-z0-9_-]{43}") String reauthenticationToken) {
        @Override public String toString(){return "OAuthRecent[redacted]";}
    }
    public record Proof(String reauthenticationToken,long expiresIn) {
        @Override public String toString(){return "OAuthProof[redacted]";}
    }
    public record Authorization(String authorizationUrl) {}
}
