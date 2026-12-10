package com.opspilot.identity.organization.validation;

import java.nio.charset.StandardCharsets;
import java.util.*;
import jakarta.validation.*;

public class OrganizationMetadataValidator implements ConstraintValidator<OrganizationMetadata, Map<String, Object>> {
    @Override
    public boolean isValid(Map<String, Object> value, ConstraintValidatorContext context) {
        return visit(value, 0, new int[]{256, 8192});
    }
    private boolean visit(Object value, int depth, int[] budget) {
        if (depth > 4 || --budget[0] < 0) return false;
        if (value == null) return true;
        if (value instanceof Map<?, ?> map) {
            if (map.size() > 32) return false;
            for (var entry : map.entrySet()) {
                if (!(entry.getKey() instanceof String key) || key.isBlank() || key.length() > 64
                        || !visit(key, depth + 1, budget) || !visit(entry.getValue(), depth + 1, budget)) return false;
            }
            return true;
        }
        if (value instanceof List<?> list) {
            return list.size() <= 32 && list.stream().allMatch(item -> visit(item, depth + 1, budget));
        }
        if (!(value instanceof String || value instanceof Number || value instanceof Boolean)) return false;
        String text = value.toString();
        budget[1] -= text.getBytes(StandardCharsets.UTF_8).length;
        return text.length() <= 1024 && budget[1] >= 0
                && !(value instanceof Double d && !Double.isFinite(d));
    }
}
