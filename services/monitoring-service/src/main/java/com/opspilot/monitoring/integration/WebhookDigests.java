package com.opspilot.monitoring.integration;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.HexFormat;
import java.util.UUID;

public final class WebhookDigests {
    private static final SecureRandom RANDOM = new SecureRandom();
    private WebhookDigests() {}

    static String token() {
        byte[] bytes = new byte[32];
        RANDOM.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    private static MessageDigest digest() {
        try { return MessageDigest.getInstance("SHA-256"); }
        catch (NoSuchAlgorithmException impossible) { throw new IllegalStateException(impossible); }
    }

    static byte[] credential(String token) {
        return digest().digest(token.getBytes(StandardCharsets.US_ASCII));
    }

    static byte[] fields(String... values) {
        var hash = digest();
        for (String value : values) {
            byte[] bytes = value == null ? null : value.getBytes(StandardCharsets.UTF_8);
            hash.update(ByteBuffer.allocate(4).putInt(bytes == null ? -1 : bytes.length).array());
            if (bytes != null) hash.update(bytes);
        }
        return hash.digest();
    }

    public static String fingerprint(UUID tenant, UUID service, UUID integration, String key) {
        return HexFormat.of().formatHex(fields("external-v1",tenant.toString(),service.toString(),integration.toString(),
                "EXTERNAL_WEBHOOK","EXTERNAL_CONDITION",key));
    }
}
