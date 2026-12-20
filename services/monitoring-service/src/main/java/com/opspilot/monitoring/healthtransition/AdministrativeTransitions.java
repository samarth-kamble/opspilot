package com.opspilot.monitoring.healthtransition;

import java.util.UUID;
import com.opspilot.monitoring.healthcheck.entity.HealthCheckConfig;
import com.opspilot.monitoring.healthtransition.enums.HealthTransitionEventType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Component
public class AdministrativeTransitions {
    private final JdbcTemplate db;
    public AdministrativeTransitions(JdbcTemplate db) { this.db = db; }

    @Transactional(propagation = Propagation.MANDATORY)
    public void record(UUID tenant, UUID service, HealthCheckConfig config, HealthTransitionEventType type) {
        db.update("""
                insert into health_transition_events(id,organization_id,service_id,health_check_config_id,
                    previous_revision,configuration_revision,event_type,observed_at)
                values (?,?,?,?,?,?,?,clock_timestamp())
                """, UUID.randomUUID(), tenant, service, config == null ? null : config.getId(),
                config == null ? null : config.getRevision()-1, config == null ? null : config.getRevision(), type.name());
    }
}
