CREATE TABLE health_transition_events (
    id UUID PRIMARY KEY,
    organization_id UUID NOT NULL,
    service_id UUID NOT NULL,
    health_check_config_id UUID NOT NULL,
    execution_id UUID NOT NULL UNIQUE,
    configuration_revision BIGINT NOT NULL CHECK (configuration_revision > 0),
    event_type VARCHAR(24) NOT NULL,
    previous_status VARCHAR(20) NOT NULL,
    current_status VARCHAR(20) NOT NULL,
    observed_at TIMESTAMPTZ NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),
    processed_at TIMESTAMPTZ,
    event_sequence BIGINT GENERATED ALWAYS AS IDENTITY,
    http_status_code INTEGER CHECK (http_status_code BETWEEN 100 AND 599),
    error_type VARCHAR(50) CHECK (error_type IN ('TIMEOUT','CONNECTION_FAILURE','DNS_FAILURE','HTTP_ERROR','TLS_ERROR')),
    CHECK ((event_type = 'SERVICE_DOWN' AND previous_status IN ('UNKNOWN','HEALTHY','DEGRADED')
                AND current_status = 'DOWN' AND error_type IS NOT NULL)
        OR (event_type = 'SERVICE_RECOVERED' AND previous_status = 'DOWN' AND current_status = 'HEALTHY'
                AND error_type IS NULL AND http_status_code IS NOT NULL)),
    FOREIGN KEY (organization_id, service_id, health_check_config_id)
        REFERENCES health_check_configs (organization_id, service_id, id),
    UNIQUE (organization_id, service_id, id, event_type)
);
CREATE INDEX health_transitions_pending ON health_transition_events (event_sequence) WHERE processed_at IS NULL;
CREATE INDEX health_transitions_history ON health_transition_events (organization_id, service_id, event_sequence);

CREATE TABLE alerts (
    id UUID PRIMARY KEY,
    organization_id UUID NOT NULL,
    service_id UUID NOT NULL,
    fingerprint VARCHAR(64) NOT NULL CHECK (fingerprint ~ '^[0-9a-f]{64}$'),
    source VARCHAR(24) NOT NULL CHECK (source = 'HEALTH_CHECK'),
    alert_type VARCHAR(32) NOT NULL CHECK (alert_type = 'SERVICE_UNAVAILABLE'),
    title VARCHAR(200) NOT NULL CHECK (title ~ '[^[:space:]]'),
    description VARCHAR(1000),
    severity VARCHAR(12) NOT NULL CHECK (severity IN ('CRITICAL','HIGH','MEDIUM','LOW','INFO')),
    status VARCHAR(12) NOT NULL CHECK (status IN ('FIRING','RESOLVED')),
    occurrence_count BIGINT NOT NULL CHECK (occurrence_count > 0),
    first_seen_at TIMESTAMPTZ NOT NULL,
    last_seen_at TIMESTAMPTZ NOT NULL CHECK (last_seen_at >= first_seen_at),
    resolved_at TIMESTAMPTZ,
    resolution_reason VARCHAR(32) CHECK (resolution_reason IN
        ('SERVICE_RECOVERED','MONITORING_PAUSED','MONITORING_RECONFIGURED','SERVICE_DEACTIVATED')),
    created_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),
    version BIGINT NOT NULL DEFAULT 0 CHECK (version >= 0),
    CHECK ((status = 'FIRING' AND resolved_at IS NULL AND resolution_reason IS NULL)
        OR (status = 'RESOLVED' AND resolved_at IS NOT NULL AND resolved_at >= first_seen_at AND resolution_reason IS NOT NULL)),
    FOREIGN KEY (organization_id, service_id) REFERENCES services (organization_id, id),
    UNIQUE (organization_id, service_id, id)
);
CREATE UNIQUE INDEX alerts_firing_fingerprint ON alerts (organization_id, fingerprint) WHERE status = 'FIRING';
CREATE INDEX alerts_service_history ON alerts (organization_id, service_id, first_seen_at DESC, id DESC);

CREATE TABLE alert_occurrences (
    id UUID PRIMARY KEY,
    organization_id UUID NOT NULL,
    service_id UUID NOT NULL,
    alert_id UUID NOT NULL,
    source_event_id UUID NOT NULL UNIQUE,
    event_type VARCHAR(24) NOT NULL,
    observed_at TIMESTAMPTZ NOT NULL,
    http_status_code INTEGER CHECK (http_status_code BETWEEN 100 AND 599),
    error_type VARCHAR(50) CHECK (error_type IN ('TIMEOUT','CONNECTION_FAILURE','DNS_FAILURE','HTTP_ERROR','TLS_ERROR')),
    created_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),
    FOREIGN KEY (organization_id, service_id, alert_id) REFERENCES alerts (organization_id, service_id, id),
    FOREIGN KEY (organization_id, service_id, source_event_id, event_type)
        REFERENCES health_transition_events (organization_id, service_id, id, event_type)
);
CREATE INDEX occurrences_alert_history ON alert_occurrences (organization_id, alert_id, observed_at DESC, id DESC);
