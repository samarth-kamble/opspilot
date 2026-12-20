CREATE TABLE alert_integrations (
    id uuid PRIMARY KEY,
    organization_id uuid NOT NULL,
    service_id uuid NOT NULL,
    name varchar(150) NOT NULL CHECK (btrim(name)<>''),
    type varchar(24) NOT NULL CHECK (type='GENERIC_WEBHOOK'),
    credential_hash bytea NOT NULL CHECK (octet_length(credential_hash)=32),
    enabled boolean NOT NULL DEFAULT true,
    created_at timestamptz NOT NULL DEFAULT clock_timestamp(),
    updated_at timestamptz NOT NULL DEFAULT clock_timestamp(),
    rotated_at timestamptz,
    version bigint NOT NULL DEFAULT 0,
    rate_window timestamptz,
    rate_count integer NOT NULL DEFAULT 0,
    UNIQUE (organization_id,service_id,id),
    FOREIGN KEY (organization_id,service_id) REFERENCES services(organization_id,id)
);
CREATE INDEX integrations_tenant_list ON alert_integrations(organization_id,created_at DESC,id DESC);

CREATE TABLE webhook_conditions (
    integration_id uuid NOT NULL REFERENCES alert_integrations(id),
    condition_key varchar(200) NOT NULL,
    highest_sequence bigint NOT NULL CHECK(highest_sequence>0),
    PRIMARY KEY(integration_id,condition_key)
);
CREATE TABLE webhook_deliveries (
    id uuid PRIMARY KEY,
    integration_id uuid NOT NULL,
    condition_key varchar(200) NOT NULL,
    event_id varchar(128) NOT NULL,
    producer_sequence bigint NOT NULL CHECK(producer_sequence>0),
    payload_hash bytea NOT NULL CHECK(octet_length(payload_hash)=32),
    status varchar(12) NOT NULL CHECK(status IN ('FIRING','RESOLVED')),
    severity varchar(12) NOT NULL CHECK(severity IN ('CRITICAL','HIGH','MEDIUM','LOW','INFO')),
    title varchar(200) NOT NULL,
    description varchar(2000),
    occurred_at timestamptz NOT NULL,
    received_at timestamptz NOT NULL DEFAULT clock_timestamp(),
    stale boolean NOT NULL,
    FOREIGN KEY(integration_id,condition_key) REFERENCES webhook_conditions(integration_id,condition_key),
    UNIQUE(integration_id,event_id),
    UNIQUE(integration_id,condition_key,producer_sequence),
    stream_type varchar(24) GENERATED ALWAYS AS (CASE WHEN stale THEN NULL WHEN status='FIRING' THEN 'EXTERNAL_FIRING' ELSE 'EXTERNAL_RESOLVED' END) STORED,
    UNIQUE(integration_id,id,stream_type)
);

ALTER TABLE health_transition_events
    ADD integration_id uuid,
    ADD delivery_id uuid UNIQUE,
    ADD FOREIGN KEY(organization_id,service_id,integration_id) REFERENCES alert_integrations(organization_id,service_id,id),
    ADD FOREIGN KEY(integration_id,delivery_id,event_type) REFERENCES webhook_deliveries(integration_id,id,stream_type),
    ADD UNIQUE(organization_id,service_id,id,integration_id);

-- Retain the exact V5 internal-event predicate, including its conditional nullability.
DO $$
DECLARE rule record;
BEGIN
    SELECT conname,pg_get_expr(conbin,conrelid) AS predicate INTO STRICT rule
      FROM pg_constraint WHERE conrelid='health_transition_events'::regclass AND contype='c'
      AND pg_get_expr(conbin,conrelid) LIKE '%SERVICE_DOWN%';
    EXECUTE format('ALTER TABLE health_transition_events DROP CONSTRAINT %I',rule.conname);
    EXECUTE format('ALTER TABLE health_transition_events ADD CONSTRAINT stream_event_shape CHECK (
      (integration_id IS NULL AND delivery_id IS NULL AND (%s)) OR
      (integration_id IS NOT NULL AND execution_id IS NULL AND previous_status IS NULL AND current_status IS NULL
       AND previous_revision IS NULL AND configuration_revision IS NULL AND health_check_config_id IS NULL
       AND http_status_code IS NULL AND error_type IS NULL AND
       ((event_type IN (''EXTERNAL_FIRING'',''EXTERNAL_RESOLVED'') AND delivery_id IS NOT NULL)
        OR (event_type IN (''INTEGRATION_DISABLED'',''EXTERNAL_RETIRED'') AND delivery_id IS NULL))))',rule.predicate);
END $$;

ALTER TABLE alerts
    ADD integration_id uuid,
    ALTER COLUMN description TYPE varchar(2000),
    DROP CONSTRAINT alerts_source_check,
    DROP CONSTRAINT alerts_alert_type_check,
    ADD FOREIGN KEY(organization_id,service_id,opening_event_id,integration_id)
        REFERENCES health_transition_events(organization_id,service_id,id,integration_id);
DO $$
DECLARE rule record;
BEGIN
    SELECT conname INTO STRICT rule FROM pg_constraint WHERE conrelid='alerts'::regclass AND contype='c'
      AND pg_get_expr(conbin,conrelid) LIKE '%num_nonnulls%';
    EXECUTE format('ALTER TABLE alerts DROP CONSTRAINT %I',rule.conname);
    SELECT conname INTO STRICT rule FROM pg_constraint WHERE conrelid='alerts'::regclass AND contype='c'
      AND pg_get_expr(conbin,conrelid) LIKE '%STATE_RECONCILED%';
    EXECUTE format('ALTER TABLE alerts DROP CONSTRAINT %I',rule.conname);
END $$;
ALTER TABLE alerts ADD CONSTRAINT alert_source_provenance CHECK (
    (source='HEALTH_CHECK' AND alert_type='SERVICE_UNAVAILABLE' AND integration_id IS NULL
      AND num_nonnulls(opening_event_id,health_check_config_id,configuration_revision) IN (0,3))
    OR (source='EXTERNAL_WEBHOOK' AND alert_type='EXTERNAL_CONDITION' AND integration_id IS NOT NULL
      AND opening_event_id IS NOT NULL AND health_check_config_id IS NULL AND configuration_revision IS NULL)),
    ADD CHECK (resolution_reason IN ('SERVICE_RECOVERED','MONITORING_PAUSED','MONITORING_RECONFIGURED',
        'SERVICE_DEACTIVATED','STATE_RECONCILED','EXTERNAL_RESOLVED','INTEGRATION_DISABLED'));
CREATE INDEX external_alerts_to_retire ON alerts(integration_id,id) WHERE status='FIRING' AND integration_id IS NOT NULL;
CREATE INDEX integration_pending_events ON health_transition_events(integration_id) WHERE processed_at IS NULL AND integration_id IS NOT NULL;

ALTER TABLE alerts ADD UNIQUE(organization_id,service_id,id,integration_id);
ALTER TABLE alert_occurrences
    ADD integration_id uuid,
    ADD CHECK ((integration_id IS NOT NULL) = (event_type IN ('EXTERNAL_FIRING','EXTERNAL_RESOLVED','EXTERNAL_RETIRED'))),
    ADD FOREIGN KEY(organization_id,service_id,alert_id,integration_id) REFERENCES alerts(organization_id,service_id,id,integration_id),
    ADD FOREIGN KEY(organization_id,service_id,source_event_id,integration_id)
        REFERENCES health_transition_events(organization_id,service_id,id,integration_id);
