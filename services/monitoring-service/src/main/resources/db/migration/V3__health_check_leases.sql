ALTER TABLE health_check_configs
    ADD COLUMN lease_owner UUID,
    ADD COLUMN lease_expires_at TIMESTAMPTZ,
    ADD COLUMN active_execution_id UUID,
    ADD COLUMN fencing_token BIGINT NOT NULL DEFAULT 0 CHECK (fencing_token >= 0),
    ADD CONSTRAINT configs_lease_metadata CHECK (
        (lease_owner IS NULL AND lease_expires_at IS NULL AND active_execution_id IS NULL)
        OR (lease_owner IS NOT NULL AND lease_expires_at IS NOT NULL AND active_execution_id IS NOT NULL
            AND fencing_token > 0 AND is_enabled AND next_check_at IS NOT NULL)
    );

DROP INDEX configs_due_idx;
CREATE INDEX configs_claimable_idx ON health_check_configs
    (GREATEST(next_check_at, COALESCE(lease_expires_at, next_check_at)), id)
    WHERE is_enabled AND next_check_at IS NOT NULL;

CREATE INDEX results_retention_idx ON health_check_results (checked_at, id);
