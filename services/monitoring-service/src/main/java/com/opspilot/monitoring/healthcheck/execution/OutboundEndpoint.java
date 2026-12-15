package com.opspilot.monitoring.healthcheck.execution;

import java.net.URI;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Shared syntax rules for saved URLs and outbound observations. This parser
 * never resolves names.
 */
public final class OutboundEndpoint {
    private static final Pattern DNS_NAME = Pattern.compile(
            "(?:[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?\\.)+(?:[a-z]{2,63}|xn--[a-z0-9-]{1,59})");

    private final URI uri;
    private final String host;
    private final int port;
    private final boolean secure;

    private OutboundEndpoint(URI uri, String host, int port, boolean secure) {
        this.uri = uri;
        this.host = host;
        this.port = port;
        this.secure = secure;
    }

    public static OutboundEndpoint parse(String value) {
        if (value == null || value.length() > 2048 || value.indexOf('\\') >= 0
                || value.chars().anyMatch(character -> character <= 32 || character >= 127)) {
            throw rejected();
        }
        final URI uri;
        try {
            uri = URI.create(value);
        } catch (IllegalArgumentException malformed) {
            throw rejected();
        }
        String host = uri.getHost();
        int port = uri.getPort();
        boolean secure = "https".equalsIgnoreCase(uri.getScheme());
        if (!(secure || "http".equalsIgnoreCase(uri.getScheme())) || host == null
                || uri.getRawUserInfo() != null || uri.getRawFragment() != null
                || uri.getRawPath().startsWith("//") || port == 0 || port > 65535
                || !uri.getRawAuthority().equals(host + (port == -1 ? "" : ":" + port))) {
            throw rejected();
        }
        String normalized = host.toLowerCase(Locale.ROOT);
        if (host.length() > 253 || !DNS_NAME.matcher(normalized).matches()
                || normalized.endsWith(".localhost") || normalized.endsWith(".local")
                || normalized.equals("metadata.google.internal")) {
            throw rejected();
        }
        return new OutboundEndpoint(uri, normalized, port == -1 ? (secure ? 443 : 80) : port, secure);
    }

    String host() {
        return host;
    }

    int port() {
        return port;
    }

    boolean secure() {
        return secure;
    }

    String authority() {
        return host + (uri.getPort() == -1 ? "" : ":" + port);
    }

    // This must stay relative so Reactor Netty uses the pre-resolved socket
    // address.
    URI requestTarget() {
        String path = uri.getRawPath().isEmpty() ? "/" : uri.getRawPath();
        return URI.create(path + (uri.getRawQuery() == null ? "" : "?" + uri.getRawQuery()));
    }

    private static IllegalArgumentException rejected() {
        return new IllegalArgumentException("Enter a valid HTTP or HTTPS URL with an allowed DNS hostname.");
    }
}
