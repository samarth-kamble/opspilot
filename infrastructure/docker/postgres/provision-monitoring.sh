#!/bin/sh
# Run from the repository root with the Monitoring application credentials exported.
set -eu
export OPSPILOT_PRESERVE_DB_PASSWORDS=${OPSPILOT_PRESERVE_DB_PASSWORDS:-false}
: "${MONITORING_DB_USER:?Export MONITORING_DB_USER}"
: "${MONITORING_DB_PASSWORD:?Export MONITORING_DB_PASSWORD}"
export MONITORING_DB_USER MONITORING_DB_PASSWORD

run_psql() {
    psql_command='exec psql -X -v ON_ERROR_STOP=1 -U "$POSTGRES_USER" -d postgres'
    if [ "$#" -eq 0 ]; then
        docker compose exec -T -e OPSPILOT_PRESERVE_DB_PASSWORDS -e MONITORING_DB_USER -e MONITORING_DB_PASSWORD postgres sh -c "$psql_command"
    elif [ "$#" -eq 2 ] && [ "$1" = --container ]; then
        docker exec -i -e OPSPILOT_PRESERVE_DB_PASSWORDS -e MONITORING_DB_USER -e MONITORING_DB_PASSWORD "$2" sh -c "$psql_command"
    else
        echo "Usage: $0 [--container postgres-container]" >&2
        exit 2
    fi
}

run_psql "$@" <<'SQL'
\getenv monitoring_user MONITORING_DB_USER
\getenv monitoring_password MONITORING_DB_PASSWORD
\set preserve_passwords false
\getenv preserve_passwords OPSPILOT_PRESERVE_DB_PASSWORDS
-- Serialize provisioning sessions without a transaction (CREATE DATABASE needs it).
SELECT pg_advisory_lock(7814052);
SELECT :'monitoring_user' = current_user OR EXISTS (
    SELECT FROM pg_roles WHERE rolname = :'monitoring_user'
    AND (rolsuper OR rolcreatedb OR rolcreaterole OR rolreplication OR rolbypassrls)
) OR EXISTS (
    SELECT FROM pg_database
    WHERE datname <> 'opspilot_monitoring' AND pg_get_userbyid(datdba) = :'monitoring_user'
) AS unsafe_role \gset
\if :unsafe_role
    \echo 'Refusing to use an administrative or shared role for the monitoring application.'
    DO $$ BEGIN RAISE EXCEPTION 'Unsafe monitoring provisioning configuration'; END $$;
\endif
SELECT EXISTS (
    SELECT FROM pg_database
    WHERE datname = 'opspilot_monitoring' AND pg_get_userbyid(datdba) <> :'monitoring_user'
) AS wrong_owner \gset
\if :wrong_owner
    \echo 'Existing monitoring database has a different owner; refusing to change ownership.'
    DO $$ BEGIN RAISE EXCEPTION 'Unsafe monitoring provisioning configuration'; END $$;
\endif
SELECT format('CREATE ROLE %I LOGIN PASSWORD %L', :'monitoring_user', :'monitoring_password')
WHERE NOT EXISTS (SELECT FROM pg_roles WHERE rolname = :'monitoring_user') \gexec
\if :preserve_passwords
\else
SELECT format('ALTER ROLE %I LOGIN PASSWORD %L', :'monitoring_user', :'monitoring_password') \gexec
\endif
SELECT format('CREATE DATABASE opspilot_monitoring OWNER %I', :'monitoring_user')
WHERE NOT EXISTS (SELECT FROM pg_database WHERE datname = 'opspilot_monitoring') \gexec
REVOKE ALL ON DATABASE opspilot_monitoring FROM PUBLIC;
SELECT format('GRANT CONNECT ON DATABASE opspilot_monitoring TO %I', :'monitoring_user') \gexec
\connect opspilot_monitoring
REVOKE CREATE ON SCHEMA public FROM PUBLIC;
SELECT format('GRANT USAGE, CREATE ON SCHEMA public TO %I', :'monitoring_user') \gexec
SQL
