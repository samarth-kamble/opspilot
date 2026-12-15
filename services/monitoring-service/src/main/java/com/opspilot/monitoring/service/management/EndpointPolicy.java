package com.opspilot.monitoring.service.management;

import java.net.URI;
import java.util.Locale;
import java.util.regex.Pattern;

import com.opspilot.monitoring.exception.MonitoringProblems.Rejected;
import org.springframework.http.HttpStatus;

final class EndpointPolicy {
    private static final Pattern DNS_NAME = Pattern.compile(
            "(?:[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?\\.)+(?:[a-z]{2,63}|xn--[a-z0-9-]{1,59})");

    private EndpointPolicy() {}

    static String checkedUrl(String value) {
        if (value == null || value.length() > 2048 || value.indexOf('\\') >= 0
                || value.chars().anyMatch(character -> character <= 32 || character >= 127)) {
            throw invalid();
        }
        final URI uri;
        try {
            uri = URI.create(value);
        } catch (IllegalArgumentException malformed) {
            throw invalid();
        }
        String host = uri.getHost();
        int port = uri.getPort();
        if (!("http".equalsIgnoreCase(uri.getScheme()) || "https".equalsIgnoreCase(uri.getScheme()))
                || host == null || uri.getRawUserInfo() != null || uri.getRawFragment() != null
                || port == 0 || port > 65535
                || !uri.getRawAuthority().equals(host + (port == -1 ? "" : ":" + port))) {
            throw invalid();
        }
        String normalizedHost = host.toLowerCase(Locale.ROOT);
        if (host.length() > 253 || !DNS_NAME.matcher(normalizedHost).matches()
                || normalizedHost.endsWith(".localhost") || normalizedHost.endsWith(".local")
                || normalizedHost.equals("metadata.google.internal")) throw invalid();
        return value;
    }

    private static Rejected invalid() {
        return new Rejected(HttpStatus.BAD_REQUEST, "Enter a valid HTTP or HTTPS URL with an allowed DNS hostname.");
    }
}
