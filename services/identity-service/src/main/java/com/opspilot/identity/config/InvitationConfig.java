package com.opspilot.identity.config;

import com.opspilot.identity.exception.InvitationException;
import com.opspilot.identity.invitation.service.InvitationDelivery;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.*;
import org.springframework.http.HttpStatus;

@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(InvitationProperties.class)
public class InvitationConfig {
    @Bean
    @org.springframework.boot.autoconfigure.condition.ConditionalOnProperty(prefix = "identity.email", name = "enabled", havingValue = "false", matchIfMissing = true)
    @ConditionalOnMissingBean(InvitationDelivery.class)
    InvitationDelivery unavailableInvitationDelivery() {
        return (id, email, organization, token, expires) -> {
            throw new InvitationException(HttpStatus.SERVICE_UNAVAILABLE, "Invitation delivery is not configured.");
        };
    }
}
