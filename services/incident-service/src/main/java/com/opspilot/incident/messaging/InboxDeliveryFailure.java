package com.opspilot.incident.messaging;

final class InboxDeliveryFailure extends RuntimeException {
    enum Category { MALFORMED, UNSUPPORTED, KEY_MISMATCH, ID_CONFLICT, DATABASE, ACKNOWLEDGEMENT }

    private final Category category;

    InboxDeliveryFailure(Category category) {
        super("Alert inbox delivery failed: " + category);
        this.category = category;
    }

    Category category() {
        return category;
    }
}
