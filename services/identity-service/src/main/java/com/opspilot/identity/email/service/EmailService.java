package com.opspilot.identity.email.service;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.*;
import java.util.regex.*;
import com.opspilot.identity.config.EmailProperties;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.core.io.ClassPathResource;
import org.springframework.mail.javamail.*;
import org.springframework.stereotype.Service;
import org.springframework.web.util.HtmlUtils;

@Service
public class EmailService {
    private final EmailTasks tasks;
    private final EmailProperties properties;
    private final ObjectProvider<JavaMailSender> senders;
    public EmailService(EmailTasks tasks, EmailProperties properties, ObjectProvider<JavaMailSender> senders) {
        this.tasks = tasks; this.properties = properties; this.senders = senders;
    }
    public String link(String path, String token) {
        String base = properties.frontendBaseUrl().toString().replaceAll("/+$", "");
        // Fragments are not transmitted in HTTP requests or Referer headers.
        return base + path + (token == null ? "" : "#token=" + token);
    }
    public void afterCommit(String recipient, String template, String subject, Map<String, String> values) {
        Map<String, String> copy = Map.copyOf(values);
        tasks.afterCommit(() -> send(recipient, template, subject, copy));
    }
    public void send(String recipient, String template, String subject, Map<String, String> values) {
        if (!properties.enabled()) return;
        try {
            JavaMailSender sender = senders.getObject();
            var message = sender.createMimeMessage();
            var helper = new MimeMessageHelper(message, true, "UTF-8");
            helper.setValidateAddresses(true);
            helper.setFrom(properties.from()); helper.setTo(recipient); helper.setSubject(subject);
            helper.setText(render(template, "txt", values), render(template, "html", values));
            sender.send(message);
        } catch (Exception failure) {
            // Exception text can contain addresses, credentials or tokenized URLs.
            throw new IllegalStateException("Email delivery failed.");
        }
    }
    public String render(String template, String extension, Map<String, String> values) {
        if (!Set.of("verification", "password-reset", "invitation", "password-changed").contains(template)
                || !Set.of("html", "txt").contains(extension)) throw new IllegalArgumentException("Unknown email template.");
        try (var input = new ClassPathResource("templates/email/" + template + "." + extension).getInputStream()) {
            String source = new String(input.readAllBytes(), StandardCharsets.UTF_8);
            Matcher matcher = Pattern.compile("\\{\\{([a-zA-Z]+)\\}\\}").matcher(source);
            return matcher.replaceAll(result -> {
                String value = values.get(result.group(1));
                if (value == null) throw new IllegalArgumentException("Missing email template value.");
                return Matcher.quoteReplacement(extension.equals("html") ? HtmlUtils.htmlEscape(value) : value);
            });
        } catch (java.io.IOException failure) { throw new IllegalStateException("Email template unavailable."); }
    }
}
