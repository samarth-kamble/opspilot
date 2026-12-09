CREATE TABLE accounts (
    id UUID PRIMARY KEY,
    user_id UUID NOT NULL REFERENCES users(id),
    account_id VARCHAR(255) NOT NULL,
    provider_id VARCHAR(50) NOT NULL,
    password_hash VARCHAR(255),
    access_token TEXT,
    refresh_token TEXT,
    id_token TEXT,
    access_token_expires_at TIMESTAMPTZ,
    refresh_token_expires_at TIMESTAMPTZ,
    scope TEXT,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT accounts_provider_account_unique UNIQUE (provider_id, account_id),
    CONSTRAINT accounts_provider_valid CHECK (provider_id IN ('credential', 'google', 'github')),
    CONSTRAINT accounts_password_provider CHECK (password_hash IS NULL OR provider_id = 'credential'),
    CONSTRAINT accounts_oauth_tokens_disabled CHECK (
        access_token IS NULL AND refresh_token IS NULL AND id_token IS NULL
    )
);
CREATE INDEX accounts_user_id ON accounts(user_id);

CREATE TABLE memberships (
    id UUID PRIMARY KEY,
    user_id UUID NOT NULL REFERENCES users(id),
    organization_id UUID NOT NULL REFERENCES organizations(id),
    role VARCHAR(20) NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT memberships_user_organization_unique UNIQUE (user_id, organization_id),
    CONSTRAINT memberships_role_valid CHECK (role IN ('OWNER', 'ADMIN', 'ENGINEER', 'VIEWER'))
);
CREATE INDEX memberships_organization_id ON memberships(organization_id);
CREATE TRIGGER accounts_updated_at BEFORE UPDATE ON accounts
FOR EACH ROW EXECUTE FUNCTION identity_touch_updated_at();
CREATE TRIGGER memberships_updated_at BEFORE UPDATE ON memberships
FOR EACH ROW EXECUTE FUNCTION identity_touch_updated_at();
