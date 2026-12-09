CREATE TABLE sessions (
    id UUID PRIMARY KEY,
    user_id UUID NOT NULL REFERENCES users(id),
    active_organization_id UUID REFERENCES organizations(id),
    token_hash VARCHAR(255) NOT NULL UNIQUE CHECK (btrim(token_hash) <> ''),
    family_id UUID NOT NULL,
    ip_address INET,
    user_agent TEXT,
    expires_at TIMESTAMPTZ NOT NULL,
    revoked_at TIMESTAMPTZ,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT sessions_active_membership FOREIGN KEY (user_id, active_organization_id)
        REFERENCES memberships(user_id, organization_id)
);
-- MATCH SIMPLE allows a null active organization; a non-null value must belong
-- to this user. Membership removal/reassignment requires clearing sessions first.
CREATE INDEX sessions_user_id ON sessions(user_id);
CREATE INDEX sessions_active_organization_id ON sessions(active_organization_id);
CREATE INDEX sessions_family_id ON sessions(family_id);
CREATE INDEX sessions_expires_at ON sessions(expires_at);

CREATE TABLE verifications (
    id UUID PRIMARY KEY,
    identifier VARCHAR(255) NOT NULL,
    value_hash VARCHAR(255) NOT NULL UNIQUE CHECK (btrim(value_hash) <> ''),
    type VARCHAR(30) NOT NULL CHECK (type IN ('EMAIL_VERIFICATION', 'PASSWORD_RESET')),
    expires_at TIMESTAMPTZ NOT NULL,
    consumed_at TIMESTAMPTZ,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP
);
CREATE INDEX verifications_identifier_type ON verifications(identifier, type);
CREATE INDEX verifications_expires_at ON verifications(expires_at);
CREATE TRIGGER sessions_updated_at BEFORE UPDATE ON sessions
FOR EACH ROW EXECUTE FUNCTION identity_touch_updated_at();
CREATE TRIGGER verifications_updated_at BEFORE UPDATE ON verifications
FOR EACH ROW EXECUTE FUNCTION identity_touch_updated_at();
