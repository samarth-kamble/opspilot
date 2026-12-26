CREATE INDEX health_transitions_pending_age_idx ON health_transition_events (created_at)
    WHERE processed_at IS NULL;
CREATE INDEX alert_outbox_pending_age_idx ON alert_outbox (created_at)
    WHERE publication_status = 'PENDING';
CREATE INDEX alert_outbox_expired_lease_idx ON alert_outbox (lease_expires_at)
    WHERE publication_status = 'PENDING' AND lease_expires_at IS NOT NULL;
CREATE INDEX alert_outbox_retry_backlog_idx ON alert_outbox (next_attempt_at)
    WHERE publication_status = 'PENDING' AND failure_category IS NOT NULL;
