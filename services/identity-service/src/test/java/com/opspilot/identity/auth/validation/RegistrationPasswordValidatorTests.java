package com.opspilot.identity.auth.validation;

import com.opspilot.identity.auth.dto.RegisterRequest;
import jakarta.validation.Validation;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class RegistrationPasswordValidatorTests {
    private final RegistrationPasswordValidator validator = new RegistrationPasswordValidator();

    @Test
    void acceptsCharacterAndUtf8ByteBoundaries() {
        assertThat(validator.isValid("a".repeat(15), null)).isTrue();
        assertThat(validator.isValid("a".repeat(72), null)).isTrue();
        assertThat(validator.isValid("😀".repeat(18), null)).isTrue();
    }

    @Test
    void rejectsShortOverlongAndMalformedUnicodePasswords() {
        for (String password : new String[]{"a".repeat(14), "a".repeat(73), "😀".repeat(14),
                "😀".repeat(19), "é".repeat(37), "a".repeat(15) + '\uD800'}) {
            assertThat(validator.isValid(password, null)).isFalse();
        }
    }

    @Test
    void beanValidationRejectsMissingOrBlankPassword() {
        try (var factory = Validation.buildDefaultValidatorFactory()) {
            var beanValidator = factory.getValidator();
            for (String password : new String[]{null, "", " ".repeat(15)}) {
                assertThat(beanValidator.validate(new RegisterRequest("Test", "user@example.com", password))).isNotEmpty();
            }
        }
    }
}
