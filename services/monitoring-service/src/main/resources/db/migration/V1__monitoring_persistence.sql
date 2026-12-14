CREATE TABLE services (
    id UUID PRIMARY KEY,
    organization_id UUID NOT NULL,
    name VARCHAR(150) NOT NULL CHECK (btrim(name) <> ''),
    slug VARCHAR(100) NOT NULL CHECK (btrim(slug) = slug AND slug <> ''),
    description TEXT,
    environment VARCHAR(20) NOT NULL CHECK (environment IN ('PRODUCTION', 'STAGING', 'DEVELOPMENT', 'TEST')),
    service_type VARCHAR(30) NOT NULL CHECK (service_type IN ('HTTP_API', 'WEB_APPLICATION', 'WORKER', 'DATABASE', 'OTHER')),
    base_url TEXT,
    is_active BOOLEAN NOT NULL DEFAULT true,
    created_by UUID NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT services_organization_id_key UNIQUE (organization_id, id)
);

CREATE UNIQUE INDEX services_organization_slug_unique ON services (organization_id, lower(slug));

CREATE TABLE health_check_configs (
    id UUID PRIMARY KEY,
    organization_id UUID NOT NULL,
    service_id UUID NOT NULL UNIQUE,
    endpoint_url TEXT NOT NULL CHECK (btrim(endpoint_url) <> ''),
    method VARCHAR(10) NOT NULL DEFAULT 'GET' CHECK (method IN ('GET', 'HEAD')),
    expected_status_min INTEGER NOT NULL DEFAULT 200,
    expected_status_max INTEGER NOT NULL DEFAULT 299,
    interval_seconds INTEGER NOT NULL DEFAULT 30 CHECK (interval_seconds > 0),
    timeout_ms INTEGER NOT NULL DEFAULT 5000 CHECK (timeout_ms > 0),
    failure_threshold INTEGER NOT NULL DEFAULT 3 CHECK (failure_threshold > 0),
    recovery_threshold INTEGER NOT NULL DEFAULT 2 CHECK (recovery_threshold > 0),
    is_enabled BOOLEAN NOT NULL DEFAULT true,
    next_check_at TIMESTAMPTZ,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT configs_organization_service_fk FOREIGN KEY (organization_id, service_id)
        REFERENCES services (organization_id, id),
    CONSTRAINT configs_organization_service_id_key UNIQUE (organization_id, service_id, id),
    CONSTRAINT configs_expected_status_range CHECK (
        expected_status_min BETWEEN 100 AND 599 AND expected_status_max BETWEEN expected_status_min AND 599
    ),
    CONSTRAINT configs_timeout_before_interval CHECK (timeout_ms < interval_seconds::bigint * 1000)
);

CREATE INDEX configs_due_idx ON health_check_configs (next_check_at, id) WHERE is_enabled AND next_check_at IS NOT NULL;

CREATE TABLE service_health_states (
    service_id UUID PRIMARY KEY,
    organization_id UUID NOT NULL,
    status VARCHAR(20) NOT NULL DEFAULT 'UNKNOWN' CHECK (status IN ('UNKNOWN', 'HEALTHY', 'DEGRADED', 'DOWN', 'PAUSED')),
    consecutive_failures INTEGER NOT NULL DEFAULT 0 CHECK (consecutive_failures >= 0),
    consecutive_successes INTEGER NOT NULL DEFAULT 0 CHECK (consecutive_successes >= 0),
    last_checked_at TIMESTAMPTZ,
    last_success_at TIMESTAMPTZ,
    last_failure_at TIMESTAMPTZ,
    last_response_time_ms BIGINT CHECK (last_response_time_ms >= 0),
    status_changed_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    version BIGINT NOT NULL DEFAULT 0 CHECK (version >= 0),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT states_organization_service_fk FOREIGN KEY (organization_id, service_id)
        REFERENCES services (organization_id, id)
);

CREATE TABLE health_check_results (
    id UUID PRIMARY KEY,
    organization_id UUID NOT NULL,
    service_id UUID NOT NULL,
    health_check_config_id UUID NOT NULL,
    is_success BOOLEAN NOT NULL,
    status_code INTEGER CHECK (status_code BETWEEN 100 AND 599),
    response_time_ms BIGINT CHECK (response_time_ms >= 0),
    error_type VARCHAR(50) CHECK (
        error_type IN ('TIMEOUT', 'CONNECTION_FAILURE', 'DNS_FAILURE', 'HTTP_ERROR', 'TLS_ERROR', 'SECURITY_BLOCKED')
    ),
    error_message VARCHAR(500),
    checked_at TIMESTAMPTZ NOT NULL,
    CONSTRAINT results_organization_service_config_fk FOREIGN KEY (organization_id, service_id, health_check_config_id)
        REFERENCES health_check_configs (organization_id, service_id, id)
);

CREATE INDEX results_service_history_idx ON health_check_results (organization_id, service_id, checked_at DESC, id DESC);

CREATE FUNCTION monitoring_touch_updated_at() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    NEW.updated_at = clock_timestamp();
    RETURN NEW;
END;
$$;

CREATE TRIGGER services_updated_at BEFORE UPDATE ON services
FOR EACH ROW EXECUTE FUNCTION monitoring_touch_updated_at();

CREATE TRIGGER configs_updated_at BEFORE UPDATE ON health_check_configs
FOR EACH ROW EXECUTE FUNCTION monitoring_touch_updated_at();

CREATE TRIGGER states_updated_at BEFORE UPDATE ON service_health_states
FOR EACH ROW EXECUTE FUNCTION monitoring_touch_updated_at();
