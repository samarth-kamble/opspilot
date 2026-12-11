package com.opspilot.identity.config;

import java.time.Instant;
import java.util.UUID;
import com.opspilot.identity.exception.InvitationException;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

import static org.assertj.core.api.Assertions.*;

class InvitationConfigTests {
    @Test void absentEmailIntegrationFailsClosedWithoutRevealingTokens() {
        var delivery = new InvitationConfig().unavailableInvitationDelivery();
        assertThatThrownBy(() -> delivery.deliver(UUID.randomUUID(), "test@example.test", "Team",
                "synthetic-secret-token", Instant.now().plusSeconds(3600)))
                .isInstanceOfSatisfying(InvitationException.class, failure -> {
                    assertThat(failure.status()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
                    assertThat(failure.getMessage()).doesNotContain("synthetic-secret-token");
                });
    }
}
