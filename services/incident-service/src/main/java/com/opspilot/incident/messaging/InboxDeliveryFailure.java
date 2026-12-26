package com.opspilot.incident.messaging;

final class InboxDeliveryFailure extends RuntimeException {
    enum Category { MALFORMED, UNSUPPORTED, KEY_MISMATCH, ID_CONFLICT, DATABASE, ACKNOWLEDGEMENT, DEAD_LETTER }

    private final Category category;

    InboxDeliveryFailure(Category category) {
        super("Alert inbox delivery failed: " + category);
        this.category = category;
    }

    Category category() {
        return category;
    }
}
