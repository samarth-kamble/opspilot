CREATE TABLE alert_event_inbox (
    event_id UUID PRIMARY KEY,
    organization_id UUID NOT NULL,
    service_id UUID NOT NULL,
    alert_id UUID NOT NULL,
    event_type VARCHAR(24) NOT NULL CHECK (event_type IN ('ALERT_OPENED', 'ALERT_RESOLVED')),
    schema_version INTEGER NOT NULL CHECK (schema_version = 1),
    event_envelope JSONB NOT NULL CHECK (jsonb_typeof(event_envelope) = 'object'),
    occurred_at TIMESTAMPTZ NOT NULL,
    received_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),
    kafka_topic VARCHAR(249) NOT NULL CHECK (kafka_topic ~ '^[A-Za-z0-9][A-Za-z0-9._-]*$'),
    kafka_partition INTEGER NOT NULL CHECK (kafka_partition >= 0),
    kafka_offset BIGINT NOT NULL CHECK (kafka_offset >= 0),
    processing_status VARCHAR(9) NOT NULL DEFAULT 'PENDING'
        CHECK (processing_status IN ('PENDING', 'PROCESSED'))
);

CREATE INDEX alert_event_inbox_tenant_pending_idx
    ON alert_event_inbox (organization_id, received_at, event_id)
    WHERE processing_status = 'PENDING';

CREATE FUNCTION protect_alert_event_inbox_receipt() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF (to_jsonb(NEW) - 'processing_status') IS DISTINCT FROM (to_jsonb(OLD) - 'processing_status') THEN
        RAISE EXCEPTION 'Inbox event and receipt metadata are immutable' USING ERRCODE = '23514';
    END IF;
    RETURN NEW;
END;
$$;

CREATE TRIGGER alert_event_inbox_immutable
    BEFORE UPDATE ON alert_event_inbox FOR EACH ROW EXECUTE FUNCTION protect_alert_event_inbox_receipt();
