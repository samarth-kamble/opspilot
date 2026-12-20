package com.opspilot.monitoring.alert.processing;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.UUID;
import com.opspilot.monitoring.alert.enums.AlertSource;
import com.opspilot.monitoring.alert.enums.AlertType;

final class AlertFingerprint {
    static String of(UUID tenant, UUID service, AlertSource source, AlertType type) {
        String encoded = String.join("|", "v1", tenant.toString(), service.toString(), source.name(), type.name());
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(encoded.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException unavailable) {
            throw new IllegalStateException("SHA-256 unavailable", unavailable);
        }
    }

    private AlertFingerprint() {}
}
