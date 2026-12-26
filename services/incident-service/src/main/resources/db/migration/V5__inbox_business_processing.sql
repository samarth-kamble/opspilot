ALTER TABLE alert_event_inbox
    ADD COLUMN processed_at TIMESTAMPTZ,
    ADD COLUMN disposition VARCHAR(24),
    ADD COLUMN attempts INTEGER NOT NULL DEFAULT 0 CHECK (attempts >= 0),
    ADD COLUMN next_attempt_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),
    ADD COLUMN failure_category VARCHAR(16) CHECK (failure_category IN ('DATABASE', 'CONTRACT', 'PROCESSING'));

ALTER TABLE alert_event_inbox DISABLE TRIGGER alert_event_inbox_immutable;
UPDATE alert_event_inbox SET disposition = 'LEGACY_PROCESSED' WHERE processing_status = 'PROCESSED';
ALTER TABLE alert_event_inbox ENABLE TRIGGER alert_event_inbox_immutable;

ALTER TABLE alert_event_inbox ADD CONSTRAINT alert_event_inbox_processing_state CHECK (
    (processing_status = 'PENDING' AND processed_at IS NULL AND disposition IS NULL)
    OR (processing_status = 'PROCESSED' AND processed_at IS NOT NULL AND disposition IS NOT NULL
        AND disposition IN ('CREATED', 'REUSED', 'ALREADY_LINKED', 'RESOLUTION_RECORDED',
            'RESOLUTION_UNMATCHED', 'RESOLUTION_DUPLICATE')
        AND failure_category IS NULL)
    OR (processing_status = 'PROCESSED' AND disposition IS NOT NULL AND disposition = 'LEGACY_PROCESSED'
        AND processed_at IS NULL AND failure_category IS NULL)
);

CREATE OR REPLACE FUNCTION protect_alert_event_inbox_receipt() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE
    mutable_columns TEXT[] := ARRAY['processing_status', 'processed_at', 'disposition',
                                    'attempts', 'next_attempt_at', 'failure_category'];
BEGIN
    IF OLD.processing_status = 'PROCESSED'
        OR (to_jsonb(NEW) - mutable_columns) IS DISTINCT FROM (to_jsonb(OLD) - mutable_columns) THEN
        RAISE EXCEPTION 'Inbox receipt or completed event is immutable' USING ERRCODE = '23514';
    END IF;
    RETURN NEW;
END;
$$;

CREATE INDEX alert_event_inbox_due_idx
    ON alert_event_inbox (next_attempt_at, received_at, event_id)
    WHERE processing_status = 'PENDING';

CREATE INDEX alert_event_inbox_opening_dependency_idx
    ON alert_event_inbox (organization_id, alert_id)
    WHERE processing_status = 'PENDING' AND event_type = 'ALERT_OPENED';

CREATE INDEX alert_event_inbox_resolution_evidence_idx
    ON alert_event_inbox (organization_id, alert_id)
    WHERE disposition = 'RESOLUTION_RECORDED';

ALTER TABLE incident_timeline DROP CONSTRAINT incident_timeline_event_type_check;
ALTER TABLE incident_timeline ADD CONSTRAINT incident_timeline_event_type_check
    CHECK (event_type IN ('INCIDENT_CREATED', 'INCIDENT_UPDATED', 'STATUS_CHANGED',
        'SEVERITY_CHANGED', 'ASSIGNED', 'UNASSIGNED', 'ALERT_LINKED', 'NOTE_ADDED', 'INCIDENT_RESOLVED',
        'ALERT_RESOLUTION_RECORDED'));
