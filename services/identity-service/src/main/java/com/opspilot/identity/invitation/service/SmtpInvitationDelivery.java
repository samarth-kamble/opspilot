package com.opspilot.identity.invitation.service;

import java.time.Instant;
import java.util.*;
import com.opspilot.identity.email.service.EmailService;
import com.opspilot.identity.invitation.repository.InvitationRepository;
import com.opspilot.identity.user.repository.UserRepository;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Primary;
import org.springframework.stereotype.Component;

@Component
@Primary
@ConditionalOnProperty(prefix = "identity.email", name = "enabled", havingValue = "true")
public class SmtpInvitationDelivery implements InvitationDelivery {
    private final EmailService email;
    private final InvitationRepository invitations;
    private final UserRepository users;
    public SmtpInvitationDelivery(EmailService email, InvitationRepository invitations, UserRepository users) {
        this.email = email; this.invitations = invitations; this.users = users;
    }
    public void deliver(UUID id, String recipient, String organization, String token, Instant expiry) {
        var invitation = invitations.findById(id).orElseThrow();
        var inviter = users.findById(invitation.getInviterId()).orElseThrow();
        email.afterCommit(recipient, "invitation", "Your OpsPilot organization invitation", Map.of(
                "organization", organization, "inviter", inviter.getName(), "role", invitation.getRole().name(),
                "link", email.link("/invitations/accept", token), "expires", expiry.toString()));
    }
}
