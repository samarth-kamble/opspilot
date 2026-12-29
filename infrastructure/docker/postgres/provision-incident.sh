#!/bin/sh
# Run from the repository root with the Incident application credentials exported.
set -eu
export OPSPILOT_PRESERVE_DB_PASSWORDS=${OPSPILOT_PRESERVE_DB_PASSWORDS:-false}
: "${INCIDENT_DB_USER:?Export INCIDENT_DB_USER}"
: "${INCIDENT_DB_PASSWORD:?Export INCIDENT_DB_PASSWORD}"
export INCIDENT_DB_USER INCIDENT_DB_PASSWORD

run_psql() {
    psql_command='exec psql -X -v ON_ERROR_STOP=1 -U "$POSTGRES_USER" -d postgres'
    if [ "$#" -eq 0 ]; then
        docker compose exec -T -e OPSPILOT_PRESERVE_DB_PASSWORDS -e INCIDENT_DB_USER -e INCIDENT_DB_PASSWORD postgres sh -c "$psql_command"
    elif [ "$#" -eq 2 ] && [ "$1" = --container ]; then
        docker exec -i -e OPSPILOT_PRESERVE_DB_PASSWORDS -e INCIDENT_DB_USER -e INCIDENT_DB_PASSWORD "$2" sh -c "$psql_command"
    else
        echo "Usage: $0 [--container postgres-container]" >&2
        exit 2
    fi
}

run_psql "$@" <<'SQL'
\getenv incident_user INCIDENT_DB_USER
\getenv incident_password INCIDENT_DB_PASSWORD
\set preserve_passwords false
\getenv preserve_passwords OPSPILOT_PRESERVE_DB_PASSWORDS
-- Serialize provisioning sessions without a transaction (CREATE DATABASE needs it).
SELECT pg_advisory_lock(7814053);
SELECT :'incident_user' = current_user OR EXISTS (
    SELECT FROM pg_roles WHERE rolname = :'incident_user'
    AND (rolsuper OR rolcreatedb OR rolcreaterole OR rolreplication OR rolbypassrls)
) OR EXISTS (
    SELECT FROM pg_database
    WHERE datname <> 'opspilot_incident' AND pg_get_userbyid(datdba) = :'incident_user'
) AS unsafe_role \gset
\if :unsafe_role
    \echo 'Refusing to use an administrative or shared role for the incident application.'
    DO $$ BEGIN RAISE EXCEPTION 'Unsafe incident provisioning configuration'; END $$;
\endif
SELECT EXISTS (
    SELECT FROM pg_database
    WHERE datname = 'opspilot_incident' AND pg_get_userbyid(datdba) <> :'incident_user'
) AS wrong_owner \gset
\if :wrong_owner
    \echo 'Existing incident database has a different owner; refusing to change ownership.'
    DO $$ BEGIN RAISE EXCEPTION 'Unsafe incident provisioning configuration'; END $$;
\endif
SELECT format('CREATE ROLE %I LOGIN PASSWORD %L', :'incident_user', :'incident_password')
WHERE NOT EXISTS (SELECT FROM pg_roles WHERE rolname = :'incident_user') \gexec
\if :preserve_passwords
\else
SELECT format('ALTER ROLE %I LOGIN PASSWORD %L', :'incident_user', :'incident_password') \gexec
\endif
SELECT format('CREATE DATABASE opspilot_incident OWNER %I', :'incident_user')
WHERE NOT EXISTS (SELECT FROM pg_database WHERE datname = 'opspilot_incident') \gexec
REVOKE ALL ON DATABASE opspilot_incident FROM PUBLIC;
SELECT format('GRANT CONNECT ON DATABASE opspilot_incident TO %I', :'incident_user') \gexec
\connect opspilot_incident
REVOKE CREATE ON SCHEMA public FROM PUBLIC;
SELECT format('GRANT USAGE, CREATE ON SCHEMA public TO %I', :'incident_user') \gexec
SQL
