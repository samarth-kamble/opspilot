#!/bin/sh
# Run from the repository root with IDENTITY_DB_USER/PASSWORD exported.
# Works on existing volumes; does not rely on docker-entrypoint-initdb.d.
set -eu
export OPSPILOT_PRESERVE_DB_PASSWORDS=${OPSPILOT_PRESERVE_DB_PASSWORDS:-false}
: "${IDENTITY_DB_USER:?Export IDENTITY_DB_USER}"
: "${IDENTITY_DB_PASSWORD:?Export IDENTITY_DB_PASSWORD}"
export IDENTITY_DB_USER IDENTITY_DB_PASSWORD

docker compose exec -T -e OPSPILOT_PRESERVE_DB_PASSWORDS -e IDENTITY_DB_USER -e IDENTITY_DB_PASSWORD postgres \
    sh -c 'exec psql -X -v ON_ERROR_STOP=1 -U "$POSTGRES_USER" -d postgres' <<'SQL'
\getenv identity_user IDENTITY_DB_USER
\getenv identity_password IDENTITY_DB_PASSWORD
\set preserve_passwords false
\getenv preserve_passwords OPSPILOT_PRESERVE_DB_PASSWORDS
-- Serialize provisioning sessions without a transaction (CREATE DATABASE needs it).
SELECT pg_advisory_lock(7814051);
SELECT :'identity_user' = current_user OR EXISTS (
    SELECT FROM pg_roles WHERE rolname = :'identity_user'
    AND (rolsuper OR rolcreatedb OR rolcreaterole OR rolreplication OR rolbypassrls)
) AS unsafe_role \gset
\if :unsafe_role
    \echo 'Refusing to use an administrative role for the identity application.'
    DO $$ BEGIN RAISE EXCEPTION 'Unsafe identity provisioning configuration'; END $$;
\endif
SELECT EXISTS (
    SELECT FROM pg_database
    WHERE datname = 'opspilot_identity' AND pg_get_userbyid(datdba) <> :'identity_user'
) AS wrong_owner \gset
\if :wrong_owner
    \echo 'Existing identity database has a different owner; refusing to change ownership.'
    DO $$ BEGIN RAISE EXCEPTION 'Unsafe identity provisioning configuration'; END $$;
\endif
SELECT format('CREATE ROLE %I LOGIN PASSWORD %L', :'identity_user', :'identity_password')
WHERE NOT EXISTS (SELECT FROM pg_roles WHERE rolname = :'identity_user') \gexec
\if :preserve_passwords
\else
SELECT format('ALTER ROLE %I LOGIN PASSWORD %L', :'identity_user', :'identity_password') \gexec
\endif
SELECT format('CREATE DATABASE opspilot_identity OWNER %I', :'identity_user')
WHERE NOT EXISTS (SELECT FROM pg_database WHERE datname = 'opspilot_identity') \gexec
REVOKE ALL ON DATABASE opspilot_identity FROM PUBLIC;
SELECT format('GRANT CONNECT ON DATABASE opspilot_identity TO %I', :'identity_user') \gexec
\connect opspilot_identity
REVOKE CREATE ON SCHEMA public FROM PUBLIC;
SELECT format('GRANT USAGE, CREATE ON SCHEMA public TO %I', :'identity_user') \gexec
SQL
