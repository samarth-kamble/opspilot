package com.opspilot.monitoring.healthtransition;

import com.opspilot.monitoring.healthcheck.observation.HealthCheckObservation;
import com.opspilot.monitoring.healthcheck.observation.ObservationProcessingResult;
import com.opspilot.monitoring.healthtransition.entity.HealthTransitionEvent;
import jakarta.persistence.EntityManager;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import static com.opspilot.monitoring.healthcheck.execution.HealthCheckOutcome.Kind.*;
import static com.opspilot.monitoring.healthstate.enums.HealthStatus.*;
import com.opspilot.monitoring.healthtransition.enums.HealthTransitionEventType;

import static com.opspilot.monitoring.healthtransition.enums.HealthTransitionEventType.*;

@Component
public class HealthTransitionCapture {
    private final EntityManager entities;

    public HealthTransitionCapture(EntityManager entities) {
        this.entities = entities;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void capture(HealthCheckObservation observation, ObservationProcessingResult result) {
        if (!result.transitioned()) return;
        var kind = observation.outcome().kind();
        HealthTransitionEventType type;
        if (kind == TARGET_FAILURE && result.currentStatus() == DOWN && result.previousStatus() != PAUSED) {
            type = SERVICE_DOWN;
        } else if (kind == SUCCESS && result.previousStatus() == DOWN && result.currentStatus() == HEALTHY) {
            type = SERVICE_RECOVERED;
        } else {
            return;
        }
        entities.persist(new HealthTransitionEvent(type, observation, result));
        entities.flush();
    }
}
