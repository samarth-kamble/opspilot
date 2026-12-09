package com.opspilot.identity.auth.validation;

import java.nio.charset.StandardCharsets;
import jakarta.validation.ConstraintValidator;
import jakarta.validation.ConstraintValidatorContext;

public class RegistrationPasswordValidator implements ConstraintValidator<RegistrationPassword, String> {
    @Override
    public boolean isValid(String value, ConstraintValidatorContext context) {
        // Null/blank validation is handled separately. Bound work before encoding.
        return value == null || (value.length() <= 72
                && value.codePointCount(0, value.length()) >= 15
                && StandardCharsets.UTF_8.newEncoder().canEncode(value)
                && value.getBytes(StandardCharsets.UTF_8).length <= 72);
    }
}
