CREATE TABLE alert_outbox (
    event_id UUID PRIMARY KEY,
    organization_id UUID NOT NULL,
    service_id UUID NOT NULL,
    aggregate_type VARCHAR(24) NOT NULL CHECK (aggregate_type = 'ALERT'),
    aggregate_id UUID NOT NULL,
    event_type VARCHAR(32) NOT NULL CHECK (event_type IN ('ALERT_OPENED', 'ALERT_RESOLVED')),
    schema_version INTEGER NOT NULL CHECK (schema_version = 1),
    payload JSONB NOT NULL,
    occurred_at TIMESTAMPTZ NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),
    publication_status VARCHAR(16) NOT NULL DEFAULT 'PENDING'
        CHECK (publication_status IN ('PENDING', 'PUBLISHED')),
    attempts INTEGER NOT NULL DEFAULT 0 CHECK (attempts >= 0),
    next_attempt_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),
    published_at TIMESTAMPTZ,
    failure_category VARCHAR(64) CHECK (failure_category ~ '^[A-Z][A-Z0-9_]*$'),
    CHECK ((publication_status = 'PUBLISHED') = (published_at IS NOT NULL)),
    CHECK (failure_category IS NULL OR (attempts > 0 AND publication_status = 'PENDING')),
    CHECK (jsonb_typeof(payload) = 'object' AND
           payload @> jsonb_build_object('alertId', aggregate_id, 'serviceId', service_id)),
    CHECK (CASE event_type
        WHEN 'ALERT_OPENED' THEN payload ? 'openingType' AND NOT (payload ?| ARRAY['resolvedAt','resolutionReason'])
        WHEN 'ALERT_RESOLVED' THEN payload ?& ARRAY['resolvedAt','resolutionReason']
    END),
    FOREIGN KEY (organization_id, service_id, aggregate_id)
        REFERENCES alerts (organization_id, service_id, id) ON DELETE RESTRICT,
    UNIQUE (organization_id, aggregate_id, event_type)
);

CREATE INDEX alert_outbox_pending ON alert_outbox (next_attempt_at, created_at, event_id)
    WHERE publication_status = 'PENDING';

-- Publication bookkeeping may change, but a retry must retain the original event.
CREATE FUNCTION protect_alert_outbox_event() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    RAISE EXCEPTION 'Alert outbox event fields are immutable';
END;
$$;

CREATE TRIGGER alert_outbox_immutable
    BEFORE UPDATE OF event_id, organization_id, service_id, aggregate_type, aggregate_id,
        event_type, schema_version, payload, occurred_at, created_at ON alert_outbox
    FOR EACH ROW EXECUTE FUNCTION protect_alert_outbox_event();
