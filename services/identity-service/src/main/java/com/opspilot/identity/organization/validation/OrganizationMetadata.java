package com.opspilot.identity.organization.validation;

import java.lang.annotation.*;
import jakarta.validation.*;

@Target({ElementType.FIELD, ElementType.PARAMETER, ElementType.RECORD_COMPONENT})
@Retention(RetentionPolicy.RUNTIME)
@Constraint(validatedBy = OrganizationMetadataValidator.class)
public @interface OrganizationMetadata {
    String message() default "Metadata exceeds permitted size or nesting limits";
    Class<?>[] groups() default {};
    Class<? extends Payload>[] payload() default {};
}
