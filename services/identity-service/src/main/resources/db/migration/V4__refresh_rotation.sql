-- Existing expiry is the absolute family deadline, copied unchanged on rotation.
ALTER TABLE sessions ADD COLUMN rotated_at TIMESTAMPTZ;
ALTER TABLE sessions ADD CONSTRAINT sessions_rotation_requires_revocation
    CHECK (rotated_at IS NULL OR revoked_at IS NOT NULL);
-- Prior milestones create one record per family. Retired records remain for
-- replay detection; a family can have at most one currently usable token.
CREATE UNIQUE INDEX sessions_one_unrevoked_token_per_family
    ON sessions(family_id) WHERE revoked_at IS NULL;
