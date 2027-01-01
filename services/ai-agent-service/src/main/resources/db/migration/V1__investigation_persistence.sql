CREATE TABLE investigations (
    id uuid PRIMARY KEY,
    organization_id uuid NOT NULL,
    incident_id uuid NOT NULL,
    requested_by uuid NOT NULL,
    status varchar(16) NOT NULL CHECK (status IN ('PENDING', 'RUNNING', 'COMPLETED', 'FAILED', 'CANCELLED')),
    created_at timestamptz NOT NULL,
    updated_at timestamptz NOT NULL,
    started_at timestamptz,
    completed_at timestamptz,
    version bigint NOT NULL DEFAULT 0 CHECK (version >= 0),
    UNIQUE (organization_id, id),
    CHECK (updated_at >= created_at),
    CHECK (started_at BETWEEN created_at AND updated_at),
    CHECK (completed_at BETWEEN coalesce(started_at, created_at) AND updated_at),
    CHECK ((status IN ('COMPLETED', 'FAILED', 'CANCELLED')) = (completed_at IS NOT NULL)),
    CHECK (status <> 'PENDING' OR started_at IS NULL),
    CHECK (status NOT IN ('RUNNING', 'COMPLETED', 'FAILED') OR started_at IS NOT NULL)
);

CREATE UNIQUE INDEX investigations_one_active
    ON investigations (organization_id, incident_id) WHERE status IN ('PENDING', 'RUNNING');
CREATE INDEX investigations_incident_history
    ON investigations (organization_id, incident_id, created_at DESC, id DESC);
CREATE INDEX investigations_status_history
    ON investigations (organization_id, status, created_at DESC, id DESC);

CREATE FUNCTION enforce_investigation_lifecycle() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF TG_OP = 'INSERT' THEN
        IF NEW.status <> 'PENDING' THEN
            RAISE EXCEPTION 'Investigations must begin pending' USING ERRCODE = '23514';
        END IF;
        RETURN NEW;
    END IF;
    IF (NEW.id, NEW.organization_id, NEW.incident_id, NEW.requested_by, NEW.created_at)
        IS DISTINCT FROM (OLD.id, OLD.organization_id, OLD.incident_id, OLD.requested_by, OLD.created_at)
        OR NEW.updated_at < OLD.updated_at
        OR (NEW.started_at IS DISTINCT FROM OLD.started_at
            AND NOT (OLD.status = 'PENDING' AND NEW.status = 'RUNNING'))
        OR (OLD.completed_at IS NOT NULL AND NEW.completed_at IS DISTINCT FROM OLD.completed_at)
        OR (OLD.status IS DISTINCT FROM NEW.status AND NOT (
            (OLD.status = 'PENDING' AND NEW.status IN ('RUNNING', 'CANCELLED'))
            OR (OLD.status = 'RUNNING' AND NEW.status IN ('COMPLETED', 'FAILED', 'CANCELLED'))
        )) THEN
        RAISE EXCEPTION 'Invalid investigation lifecycle update' USING ERRCODE = '23514';
    END IF;
    RETURN NEW;
END;
$$;

CREATE TRIGGER investigations_lifecycle BEFORE INSERT OR UPDATE ON investigations
    FOR EACH ROW EXECUTE FUNCTION enforce_investigation_lifecycle();

CREATE TABLE investigation_results (
    investigation_id uuid PRIMARY KEY,
    organization_id uuid NOT NULL,
    probable_root_cause varchar(4000) NOT NULL CHECK (probable_root_cause ~ '[^[:space:]]'),
    summary varchar(8000) NOT NULL CHECK (summary ~ '[^[:space:]]'),
    recovery_steps jsonb NOT NULL CHECK (
        jsonb_typeof(recovery_steps) = 'array' AND octet_length(recovery_steps::text) <= 16000
        AND NOT jsonb_path_exists(recovery_steps, '$[*] ? (@.type() != "string")')
    ),
    confidence varchar(16) NOT NULL CHECK (confidence IN ('LOW', 'MEDIUM', 'HIGH')),
    limitations jsonb NOT NULL CHECK (
        jsonb_typeof(limitations) = 'array' AND octet_length(limitations::text) <= 16000
        AND NOT jsonb_path_exists(limitations, '$[*] ? (@.type() != "string")')
    ),
    model_identifier varchar(160) NOT NULL CHECK (model_identifier ~ '[^[:space:]]'),
    created_at timestamptz NOT NULL,
    FOREIGN KEY (organization_id, investigation_id) REFERENCES investigations (organization_id, id)
);

CREATE TABLE investigation_evidence (
    id uuid PRIMARY KEY,
    investigation_id uuid NOT NULL,
    organization_id uuid NOT NULL,
    source_type varchar(32) NOT NULL CHECK (source_type IN (
        'INCIDENT_DETAILS', 'INCIDENT_TIMELINE', 'ALERT', 'HEALTH_OBSERVATION', 'KNOWLEDGE_DOCUMENT'
    )),
    source_reference varchar(512) NOT NULL CHECK (source_reference ~ '[^[:space:]]'),
    content varchar(16000) NOT NULL CHECK (content ~ '[^[:space:]]'),
    captured_at timestamptz NOT NULL,
    FOREIGN KEY (organization_id, investigation_id) REFERENCES investigations (organization_id, id)
);

CREATE INDEX investigation_evidence_listing
    ON investigation_evidence (organization_id, investigation_id, captured_at, id);
