CREATE TABLE invitations (
    id UUID PRIMARY KEY,
    organization_id UUID NOT NULL REFERENCES organizations(id),
    inviter_id UUID NOT NULL REFERENCES users(id),
    email VARCHAR(255) NOT NULL,
    role VARCHAR(20) NOT NULL,
    token_hash VARCHAR(255) NOT NULL UNIQUE,
    status VARCHAR(20) NOT NULL DEFAULT 'PENDING',
    expires_at TIMESTAMPTZ NOT NULL,
    accepted_at TIMESTAMPTZ,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT invitations_email_normalized CHECK (email = lower(btrim(email)) AND email <> ''),
    CONSTRAINT invitations_role_valid CHECK (role IN ('ADMIN', 'ENGINEER', 'VIEWER')),
    CONSTRAINT invitations_status_valid CHECK (status IN ('PENDING', 'ACCEPTED', 'REJECTED', 'REVOKED', 'EXPIRED')),
    CONSTRAINT invitations_hash_valid CHECK (token_hash ~ '^[0-9a-f]{64}$'),
    CONSTRAINT invitations_acceptance_valid CHECK ((status = 'ACCEPTED') = (accepted_at IS NOT NULL)),
    CONSTRAINT invitations_expiry_valid CHECK (expires_at > created_at)
);
-- Clock-dependent predicates cannot enforce uniqueness. Expire stale pending
-- rows under the organization lock before inserting or reactivating a pending row.
CREATE UNIQUE INDEX invitations_one_pending_email ON invitations(organization_id, email) WHERE status = 'PENDING';
CREATE INDEX invitations_organization_page ON invitations(organization_id, created_at DESC, id DESC);
CREATE INDEX invitations_inviter ON invitations(inviter_id);
CREATE INDEX invitations_pending_expiry ON invitations(expires_at) WHERE status = 'PENDING';
CREATE TRIGGER invitations_updated_at BEFORE UPDATE ON invitations
    FOR EACH ROW EXECUTE FUNCTION identity_touch_updated_at();
