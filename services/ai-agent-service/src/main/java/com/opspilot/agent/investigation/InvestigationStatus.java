package com.opspilot.agent.investigation;

public enum InvestigationStatus {
    PENDING, RUNNING, COMPLETED, FAILED, CANCELLED;

    boolean allows(InvestigationStatus next) {
        return switch (this) {
            case PENDING -> next == RUNNING || next == CANCELLED;
            case RUNNING -> next == COMPLETED || next == FAILED || next == CANCELLED;
            case COMPLETED, FAILED, CANCELLED -> false;
        };
    }
}
