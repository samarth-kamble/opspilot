ALTER TABLE incident_timeline DROP CONSTRAINT incident_timeline_event_type_check;
ALTER TABLE incident_timeline ADD CONSTRAINT incident_timeline_event_type_check
    CHECK (event_type IN ('INCIDENT_CREATED', 'INCIDENT_UPDATED', 'STATUS_CHANGED',
        'SEVERITY_CHANGED', 'ASSIGNED', 'UNASSIGNED', 'ALERT_LINKED', 'NOTE_ADDED', 'INCIDENT_RESOLVED'));
