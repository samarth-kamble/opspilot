ALTER TABLE alert_event_inbox DROP CONSTRAINT alert_event_inbox_processing_status_check;
ALTER TABLE alert_event_inbox ALTER COLUMN processing_status TYPE VARCHAR(12);
ALTER TABLE alert_event_inbox ADD CONSTRAINT alert_event_inbox_processing_status_check
    CHECK (processing_status IN ('PENDING', 'PROCESSED', 'QUARANTINED'));

ALTER TABLE alert_event_inbox ADD COLUMN quarantined_at TIMESTAMPTZ;
ALTER TABLE alert_event_inbox DROP CONSTRAINT alert_event_inbox_processing_state;
ALTER TABLE alert_event_inbox ADD CONSTRAINT alert_event_inbox_processing_state CHECK (
    (processing_status = 'PENDING' AND processed_at IS NULL AND disposition IS NULL AND quarantined_at IS NULL)
    OR (processing_status = 'QUARANTINED' AND processed_at IS NULL AND disposition IS NULL
        AND quarantined_at IS NOT NULL AND failure_category IS NOT NULL AND attempts > 0)
    OR (processing_status = 'PROCESSED' AND disposition IS NOT NULL AND quarantined_at IS NULL
        AND failure_category IS NULL AND (
            (processed_at IS NOT NULL AND disposition IN ('CREATED', 'REUSED', 'ALREADY_LINKED',
                'RESOLUTION_RECORDED', 'RESOLUTION_UNMATCHED', 'RESOLUTION_DUPLICATE'))
            OR (processed_at IS NULL AND disposition = 'LEGACY_PROCESSED')
        ))
);

CREATE OR REPLACE FUNCTION protect_alert_event_inbox_receipt() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE
    mutable_columns TEXT[] := ARRAY['processing_status', 'processed_at', 'disposition',
                                    'attempts', 'next_attempt_at', 'failure_category', 'quarantined_at'];
BEGIN
    IF OLD.processing_status = 'PROCESSED'
        OR (to_jsonb(NEW) - mutable_columns) IS DISTINCT FROM (to_jsonb(OLD) - mutable_columns) THEN
        RAISE EXCEPTION 'Inbox receipt or completed event is immutable' USING ERRCODE = '23514';
    END IF;
    RETURN NEW;
END;
$$;

DROP INDEX alert_event_inbox_opening_dependency_idx;
CREATE INDEX alert_event_inbox_opening_dependency_idx
    ON alert_event_inbox (organization_id, alert_id)
    WHERE processing_status IN ('PENDING', 'QUARANTINED') AND event_type = 'ALERT_OPENED';

CREATE INDEX alert_event_inbox_pending_age_idx ON alert_event_inbox (received_at)
    WHERE processing_status = 'PENDING';
CREATE INDEX alert_event_inbox_retry_backlog_idx ON alert_event_inbox (next_attempt_at)
    WHERE processing_status = 'PENDING' AND failure_category IS NOT NULL;
CREATE INDEX alert_event_inbox_quarantine_idx ON alert_event_inbox (quarantined_at)
    WHERE processing_status = 'QUARANTINED';

CREATE TABLE alert_event_inbox_recovery_audit (
    audit_id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    event_id UUID NOT NULL REFERENCES alert_event_inbox(event_id),
    organization_id UUID NOT NULL,
    action VARCHAR(16) NOT NULL CHECK (action IN ('QUARANTINED', 'REQUEUED')),
    recorded_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),
    quarantined_at TIMESTAMPTZ NOT NULL,
    attempts INTEGER NOT NULL CHECK (attempts > 0),
    failure_category VARCHAR(16) NOT NULL CHECK (failure_category IN ('DATABASE', 'CONTRACT', 'PROCESSING')),
    database_actor NAME NOT NULL DEFAULT session_user,
    operator_reason VARCHAR(400),
    CHECK ((action = 'REQUEUED') = (operator_reason IS NOT NULL))
);
CREATE INDEX alert_event_inbox_recovery_history_idx
    ON alert_event_inbox_recovery_audit (organization_id, event_id, audit_id);

CREATE FUNCTION requeue_quarantined_alert_event(
    p_event UUID, p_organization UUID, p_expected_state TEXT, p_quarantined_at TIMESTAMPTZ, p_reason TEXT
) RETURNS BOOLEAN
LANGUAGE plpgsql SECURITY DEFINER
AS $$
DECLARE
    prior alert_event_inbox%ROWTYPE;
BEGIN
    IF p_expected_state IS DISTINCT FROM 'QUARANTINED'
        OR p_event IS NULL OR p_organization IS NULL OR p_quarantined_at IS NULL
        OR p_reason IS NULL OR char_length(p_reason) > 400 OR p_reason !~ '[^[:space:]]'
        OR p_reason ~ '[[:cntrl:]]' THEN
        RAISE EXCEPTION 'Invalid quarantine recovery parameters' USING ERRCODE = '22023';
    END IF;

    SELECT * INTO prior FROM alert_event_inbox
    WHERE event_id = p_event AND organization_id = p_organization
        AND processing_status = p_expected_state AND quarantined_at = p_quarantined_at
    FOR UPDATE;
    IF NOT FOUND THEN RETURN FALSE; END IF;

    INSERT INTO alert_event_inbox_recovery_audit
        (event_id, organization_id, action, quarantined_at, attempts, failure_category, operator_reason)
    VALUES (prior.event_id, prior.organization_id, 'REQUEUED', prior.quarantined_at,
        prior.attempts, prior.failure_category, p_reason);
    UPDATE alert_event_inbox
    SET processing_status = 'PENDING', attempts = 0, failure_category = NULL,
        quarantined_at = NULL, next_attempt_at = clock_timestamp()
    WHERE event_id = prior.event_id;
    RETURN TRUE;
END;
$$;

-- Resolve only objects in the migration schema, with temporary objects last.
DO $$
BEGIN
    EXECUTE format(
        'ALTER FUNCTION %I.requeue_quarantined_alert_event(uuid,uuid,text,timestamptz,text) SET search_path TO pg_catalog, %I, pg_temp',
        current_schema(), current_schema());
END;
$$;
REVOKE ALL ON FUNCTION requeue_quarantined_alert_event(UUID, UUID, TEXT, TIMESTAMPTZ, TEXT) FROM PUBLIC;
