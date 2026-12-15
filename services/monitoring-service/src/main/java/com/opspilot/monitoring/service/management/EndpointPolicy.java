package com.opspilot.monitoring.service.management;

import com.opspilot.monitoring.exception.MonitoringProblems.Rejected;
import com.opspilot.monitoring.healthcheck.execution.OutboundEndpoint;
import org.springframework.http.HttpStatus;

final class EndpointPolicy {
    private EndpointPolicy() {
    }

    static String checkedUrl(String value) {
        try {
            OutboundEndpoint.parse(value);
            return value;
        } catch (IllegalArgumentException rejected) {
            throw new Rejected(HttpStatus.BAD_REQUEST, rejected.getMessage());
        }
    }
}
