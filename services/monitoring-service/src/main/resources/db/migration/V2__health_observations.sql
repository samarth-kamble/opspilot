ALTER TABLE health_check_configs
    ADD COLUMN revision BIGINT NOT NULL DEFAULT 1 CHECK (revision > 0);

ALTER TABLE service_health_states
    ADD COLUMN last_observation_at TIMESTAMPTZ;

ALTER TABLE health_check_results
    ADD COLUMN execution_id UUID UNIQUE,
    ADD COLUMN configuration_revision BIGINT CHECK (configuration_revision > 0),
    ADD COLUMN outcome_kind VARCHAR(20),
    ADD CONSTRAINT results_observation_metadata CHECK (
        (execution_id IS NULL AND configuration_revision IS NULL AND outcome_kind IS NULL)
        OR (execution_id IS NOT NULL AND configuration_revision IS NOT NULL
            AND outcome_kind IS NOT NULL
            AND outcome_kind IN ('SUCCESS', 'TARGET_FAILURE', 'INTERNAL_FAILURE', 'SECURITY_REJECTED')
            AND is_success = (outcome_kind = 'SUCCESS'))
    ),
    DROP CONSTRAINT health_check_results_error_type_check,
    ADD CONSTRAINT results_error_type CHECK (
        error_type IN ('TIMEOUT', 'CONNECTION_FAILURE', 'DNS_FAILURE', 'HTTP_ERROR', 'TLS_ERROR',
            'SECURITY_BLOCKED', 'INVALID_CONFIGURATION', 'CAPACITY_EXCEEDED', 'INTERNAL_ERROR')
    );
