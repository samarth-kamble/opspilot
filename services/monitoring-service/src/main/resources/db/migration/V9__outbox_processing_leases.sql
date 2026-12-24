ALTER TABLE alert_outbox
    ADD COLUMN lease_owner UUID,
    ADD COLUMN lease_expires_at TIMESTAMPTZ,
    ADD COLUMN fencing_token BIGINT NOT NULL DEFAULT 0 CHECK (fencing_token >= 0),
    ADD CONSTRAINT alert_outbox_lease CHECK (
        (lease_owner IS NULL AND lease_expires_at IS NULL)
        OR (lease_owner IS NOT NULL AND lease_owner <> '00000000-0000-0000-0000-000000000000'
            AND lease_expires_at IS NOT NULL AND isfinite(lease_expires_at)
            AND publication_status = 'PENDING' AND fencing_token > 0 AND attempts > 0)
    );

-- Keep V8's due-time index for inspection. Claims also wait for any lease to expire.
CREATE INDEX alert_outbox_claimable ON alert_outbox
    (GREATEST(next_attempt_at, COALESCE(lease_expires_at, next_attempt_at)), created_at, event_id)
    WHERE publication_status = 'PENDING';

CREATE INDEX alert_outbox_pending_openings ON alert_outbox (organization_id, aggregate_id)
    WHERE publication_status = 'PENDING' AND event_type = 'ALERT_OPENED';
