package com.opspilot.identity.config;

import java.util.Properties;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.autoconfigure.condition.*;
import org.springframework.context.annotation.*;
import org.springframework.core.env.Environment;
import org.springframework.mail.javamail.*;

@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties({EmailProperties.class, RecoveryProperties.class})
public class EmailConfig {
    @Bean
    org.springframework.beans.factory.InitializingBean emailSecurityPolicy(EmailProperties properties, Environment environment) {
        return () -> validateProduction(properties, environment);
    }
    @Bean
    @ConditionalOnProperty(prefix = "identity.email", name = "enabled", havingValue = "true")
    @ConditionalOnMissingBean(JavaMailSender.class)
    JavaMailSender identityMailSender(EmailProperties properties, Environment environment) {
        validateProduction(properties, environment);
        var smtp = properties.smtp();
        var sender = new JavaMailSenderImpl();
        sender.setHost(smtp.host()); sender.setPort(smtp.port()); sender.setDefaultEncoding("UTF-8");
        sender.setUsername(smtp.username()); sender.setPassword(smtp.password());
        Properties options = new Properties();
        options.setProperty("mail.smtp.auth", Boolean.toString(smtp.auth()));
        options.setProperty("mail.smtp.starttls.enable", Boolean.toString(smtp.starttls()));
        options.setProperty("mail.smtp.starttls.required", Boolean.toString(smtp.starttls()));
        options.setProperty("mail.smtp.ssl.enable", Boolean.toString(smtp.ssl()));
        options.setProperty("mail.smtp.ssl.checkserveridentity", "true");
        options.setProperty("mail.smtp.connectiontimeout", Integer.toString(smtp.connectionTimeout()));
        options.setProperty("mail.smtp.timeout", Integer.toString(smtp.readTimeout()));
        options.setProperty("mail.smtp.writetimeout", Integer.toString(smtp.writeTimeout()));
        options.setProperty("mail.debug", "false");
        sender.setJavaMailProperties(options);
        return sender;
    }
    public static void validateProduction(EmailProperties properties, Environment environment) {
        boolean local = java.util.Arrays.asList(environment.getActiveProfiles()).contains("local-dev");
        var smtp = properties.smtp();
        if (properties.enabled() && !local && (!smtp.auth() || !(smtp.starttls() || smtp.ssl())
                || smtp.username() == null || smtp.username().isBlank() || smtp.password() == null || smtp.password().isBlank()
                || !"https".equals(properties.frontendBaseUrl().getScheme())))
            throw new IllegalArgumentException("Production email requires authenticated encrypted SMTP and HTTPS frontend links.");
    }
}
