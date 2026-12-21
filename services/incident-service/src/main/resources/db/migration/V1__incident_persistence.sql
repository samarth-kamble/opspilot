CREATE TABLE incidents (
    id uuid PRIMARY KEY,
    organization_id uuid NOT NULL,
    title varchar(200) NOT NULL CHECK (title ~ '[^[:space:]]'),
    description varchar(4000),
    severity varchar(16) NOT NULL CHECK (severity IN ('CRITICAL','HIGH','MEDIUM','LOW')),
    status varchar(16) NOT NULL CHECK (status IN ('OPEN','INVESTIGATING','MITIGATED','RESOLVED')),
    source varchar(24) NOT NULL CHECK (source IN ('MANUAL','ALERT_CORRELATION')),
    assigned_to uuid,
    created_by uuid,
    opened_at timestamptz NOT NULL,
    investigating_at timestamptz,
    mitigated_at timestamptz,
    resolved_at timestamptz,
    resolution_summary varchar(4000),
    root_cause varchar(4000),
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now(),
    version bigint NOT NULL DEFAULT 0 CHECK (version >= 0),
    UNIQUE (organization_id, id),
    CHECK (updated_at >= created_at),
    CHECK ((status = 'RESOLVED') = (resolved_at IS NOT NULL)),
    CHECK (status <> 'INVESTIGATING' OR investigating_at IS NOT NULL),
    CHECK (status <> 'MITIGATED' OR mitigated_at IS NOT NULL),
    CHECK (status <> 'OPEN' OR investigating_at IS NULL),
    CHECK (status IN ('MITIGATED','RESOLVED') OR mitigated_at IS NULL),
    CHECK (investigating_at >= opened_at),
    CHECK (mitigated_at >= coalesce(investigating_at, opened_at)),
    CHECK (resolved_at >= coalesce(mitigated_at, investigating_at, opened_at))
);

CREATE INDEX incidents_listing ON incidents (organization_id, opened_at DESC, id DESC);
CREATE INDEX incidents_status ON incidents (organization_id, status, opened_at DESC, id DESC);
CREATE INDEX incidents_severity ON incidents (organization_id, severity, opened_at DESC, id DESC);
CREATE INDEX incidents_assignee ON incidents (organization_id, assigned_to, opened_at DESC, id DESC);

CREATE TABLE incident_alerts (
    id uuid PRIMARY KEY,
    organization_id uuid NOT NULL,
    incident_id uuid NOT NULL,
    alert_id uuid NOT NULL,
    service_id uuid NOT NULL,
    linked_at timestamptz NOT NULL,
    linked_by uuid,
    FOREIGN KEY (organization_id, incident_id) REFERENCES incidents (organization_id, id),
    UNIQUE (organization_id, alert_id)
);

CREATE INDEX incident_alerts_listing ON incident_alerts (organization_id, incident_id, linked_at, id);

CREATE TABLE incident_timeline (
    id uuid PRIMARY KEY,
    organization_id uuid NOT NULL,
    incident_id uuid NOT NULL,
    event_type varchar(32) NOT NULL CHECK (event_type IN (
        'INCIDENT_CREATED','STATUS_CHANGED','SEVERITY_CHANGED','ASSIGNED',
        'UNASSIGNED','ALERT_LINKED','NOTE_ADDED','INCIDENT_RESOLVED')),
    actor_type varchar(8) NOT NULL CHECK (actor_type IN ('USER','SYSTEM')),
    actor_id uuid,
    message varchar(2000) NOT NULL CHECK (message ~ '[^[:space:]]'),
    occurred_at timestamptz NOT NULL,
    created_at timestamptz NOT NULL DEFAULT now(),
    FOREIGN KEY (organization_id, incident_id) REFERENCES incidents (organization_id, id),
    CHECK ((actor_type = 'USER') = (actor_id IS NOT NULL))
);

CREATE INDEX incident_timeline_listing ON incident_timeline (organization_id, incident_id, occurred_at, id);
