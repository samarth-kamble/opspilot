package com.opspilot.identity.config;

import java.net.URI;
import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.mail.javamail.JavaMailSenderImpl;

import static org.assertj.core.api.Assertions.*;

class EmailConfigTests {
    private EmailProperties properties(boolean auth, boolean tls, String base) {
        return new EmailProperties(true, URI.create(base), "no-reply@opspilot.test",
                new EmailProperties.Smtp("localhost", 1025, "synthetic-user", "synthetic-secret", auth, tls, false, 5000, 5000, 5000));
    }
    @Test void productionRejectsUnauthenticatedUnencryptedSmtpAndHttpLinks() {
        for (var value : java.util.List.of(properties(false, true, "https://opspilot.test"),
                properties(true, false, "https://opspilot.test"), properties(true, true, "http://localhost:3000")))
            assertThatThrownBy(() -> EmailConfig.validateProduction(value, new MockEnvironment())).isInstanceOf(IllegalArgumentException.class);
        EmailConfig.validateProduction(properties(true, true, "https://opspilot.test"), new MockEnvironment());
        assertThat(properties(true, true, "https://opspilot.test").toString()).doesNotContain("synthetic-secret");
    }
    @Test void explicitLocalDevelopmentAllowsMailpitAndEnforcesBoundedSmtpOptions() {
        MockEnvironment local = new MockEnvironment(); local.setActiveProfiles("local-dev");
        var sender = (JavaMailSenderImpl) new EmailConfig().identityMailSender(properties(false, false, "http://localhost:3000"), local);
        assertThat(sender.getPort()).isEqualTo(1025);
        assertThat(sender.getJavaMailProperties()).containsEntry("mail.smtp.auth", "false")
                .containsEntry("mail.smtp.connectiontimeout", "5000").containsEntry("mail.smtp.writetimeout", "5000")
                .containsEntry("mail.smtp.timeout", "5000").containsEntry("mail.debug", "false");
    }
    @Test void trustedFrontendUrlRejectsUserInfoQueriesFragmentsAndNonHttpSchemes() {
        for (String base : java.util.List.of("https://user@opspilot.test", "https://opspilot.test?url=other", "https://opspilot.test#token=secret", "javascript:alert(1)"))
            assertThatThrownBy(() -> properties(true, true, base)).isInstanceOf(IllegalArgumentException.class);
    }
}
