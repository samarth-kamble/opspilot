ALTER TABLE health_transition_events
    DROP CONSTRAINT health_transition_events_check,
    ALTER COLUMN execution_id DROP NOT NULL,
    ALTER COLUMN health_check_config_id DROP NOT NULL,
    ALTER COLUMN configuration_revision DROP NOT NULL,
    ALTER COLUMN previous_status DROP NOT NULL,
    ALTER COLUMN current_status DROP NOT NULL,
    ADD COLUMN previous_revision BIGINT CHECK (previous_revision > 0),
    ADD COLUMN attempts INTEGER NOT NULL DEFAULT 0 CHECK (attempts >= 0),
    ADD COLUMN retry_at TIMESTAMPTZ,
    ADD COLUMN last_attempt_at TIMESTAMPTZ,
    ADD COLUMN failure_category VARCHAR(24) CHECK (failure_category IN ('PROCESSING_FAILURE')),
    ADD CHECK ((retry_at IS NULL AND failure_category IS NULL) OR
        (processed_at IS NULL AND attempts > 0 AND last_attempt_at IS NOT NULL AND retry_at IS NOT NULL AND failure_category IS NOT NULL)),
    ADD FOREIGN KEY (organization_id,service_id) REFERENCES services(organization_id,id),
    ADD CHECK ((health_check_config_id IS NULL) = (configuration_revision IS NULL)),
    ADD CHECK (
        (execution_id IS NOT NULL AND configuration_revision IS NOT NULL AND previous_revision IS NULL
            AND previous_status IS NOT NULL AND current_status IS NOT NULL AND
            ((event_type='SERVICE_DOWN' AND previous_status IN ('HEALTHY','UNKNOWN','DEGRADED')
                AND current_status='DOWN' AND error_type IS NOT NULL)
             OR (event_type='SERVICE_RECOVERED' AND previous_status='DOWN' AND current_status='HEALTHY'
                AND error_type IS NULL AND http_status_code IS NOT NULL)))
        OR (execution_id IS NULL AND previous_status IS NULL AND current_status IS NULL AND error_type IS NULL
            AND http_status_code IS NULL AND
            ((event_type IN ('MONITORING_PAUSED','MONITORING_RESUMED','MONITORING_RECONFIGURED','SERVICE_DEACTIVATED')
                AND ((previous_revision IS NOT NULL AND configuration_revision IS NOT NULL
                      AND previous_revision = configuration_revision - 1)
                  OR (event_type IN ('SERVICE_DEACTIVATED','MONITORING_PAUSED') AND previous_revision IS NULL AND configuration_revision IS NULL)))
             OR (event_type IN ('RECONCILED_DOWN','STATE_RECONCILED') AND previous_revision IS NULL
                AND (event_type='STATE_RECONCILED' OR configuration_revision IS NOT NULL)))))
    , ADD UNIQUE (organization_id,service_id,id,health_check_config_id,configuration_revision);

CREATE UNIQUE INDEX transition_admin_revision ON health_transition_events(service_id,configuration_revision,event_type)
    NULLS NOT DISTINCT WHERE event_type IN ('MONITORING_PAUSED','MONITORING_RESUMED','MONITORING_RECONFIGURED','SERVICE_DEACTIVATED');
CREATE INDEX transition_service_head ON health_transition_events(service_id,event_sequence) WHERE processed_at IS NULL;

ALTER TABLE alerts
    DROP CONSTRAINT alerts_resolution_reason_check,
    ADD CHECK (resolution_reason IN ('SERVICE_RECOVERED','MONITORING_PAUSED','MONITORING_RECONFIGURED','SERVICE_DEACTIVATED','STATE_RECONCILED')),
    ADD COLUMN opening_event_id UUID UNIQUE,
    ADD COLUMN health_check_config_id UUID,
    ADD COLUMN configuration_revision BIGINT,
    ADD CHECK (num_nonnulls(opening_event_id,health_check_config_id,configuration_revision) IN (0,3)),
    ADD FOREIGN KEY (organization_id,service_id,opening_event_id,health_check_config_id,configuration_revision)
        REFERENCES health_transition_events(organization_id,service_id,id,health_check_config_id,configuration_revision);
CREATE INDEX alerts_active_service ON alerts(service_id,id) WHERE status='FIRING';
CREATE INDEX states_down_service ON service_health_states(service_id) WHERE status='DOWN';
