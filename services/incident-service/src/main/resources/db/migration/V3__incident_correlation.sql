ALTER TABLE incidents ADD COLUMN correlation_service_id uuid,
    ADD CONSTRAINT incidents_correlation_source CHECK (
        (source = 'ALERT_CORRELATION') = (correlation_service_id IS NOT NULL)
    );

CREATE UNIQUE INDEX incidents_active_correlation
    ON incidents (organization_id, correlation_service_id)
    WHERE source = 'ALERT_CORRELATION' AND status <> 'RESOLVED';
