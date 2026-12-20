ALTER TABLE alerts
    ADD COLUMN acknowledged_at TIMESTAMPTZ,
    ADD COLUMN acknowledged_by UUID,
    ADD CONSTRAINT alerts_acknowledgement_pair CHECK ((acknowledged_at IS NULL) = (acknowledged_by IS NULL));
