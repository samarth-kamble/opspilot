#!/bin/sh
# Run from the repository root with the AI Agent application credentials exported.
set -eu
: "${AI_AGENT_DB_USER:?Export AI_AGENT_DB_USER}"
: "${AI_AGENT_DB_PASSWORD:?Export AI_AGENT_DB_PASSWORD}"
export AI_AGENT_DB_USER AI_AGENT_DB_PASSWORD

run_psql() {
    psql_command='exec psql -X -v ON_ERROR_STOP=1 -U "$POSTGRES_USER" -d postgres'
    if [ "$#" -eq 0 ]; then
        docker compose exec -T -e AI_AGENT_DB_USER -e AI_AGENT_DB_PASSWORD postgres sh -c "$psql_command"
    elif [ "$#" -eq 2 ] && [ "$1" = --container ]; then
        docker exec -i -e AI_AGENT_DB_USER -e AI_AGENT_DB_PASSWORD "$2" sh -c "$psql_command"
    else
        echo "Usage: $0 [--container postgres-container]" >&2
        exit 2
    fi
}

run_psql "$@" <<'SQL'
\getenv ai_agent_user AI_AGENT_DB_USER
\getenv ai_agent_password AI_AGENT_DB_PASSWORD
-- Serialize provisioning sessions without a transaction (CREATE DATABASE needs it).
SELECT pg_advisory_lock(7814054);
SELECT :'ai_agent_user' = current_user OR EXISTS (
    SELECT FROM pg_roles WHERE rolname = :'ai_agent_user'
    AND (rolsuper OR rolcreatedb OR rolcreaterole OR rolreplication OR rolbypassrls)
) OR EXISTS (
    SELECT FROM pg_database
    WHERE datname <> 'opspilot_ai_agent' AND pg_get_userbyid(datdba) = :'ai_agent_user'
) AS unsafe_role \gset
\if :unsafe_role
    \echo 'Refusing to use an administrative or shared role for the ai_agent application.'
    DO $$ BEGIN RAISE EXCEPTION 'Unsafe ai_agent provisioning configuration'; END $$;
\endif
SELECT EXISTS (
    SELECT FROM pg_database
    WHERE datname = 'opspilot_ai_agent' AND pg_get_userbyid(datdba) <> :'ai_agent_user'
) AS wrong_owner \gset
\if :wrong_owner
    \echo 'Existing ai_agent database has a different owner; refusing to change ownership.'
    DO $$ BEGIN RAISE EXCEPTION 'Unsafe ai_agent provisioning configuration'; END $$;
\endif
SELECT format('CREATE ROLE %I LOGIN PASSWORD %L', :'ai_agent_user', :'ai_agent_password')
WHERE NOT EXISTS (SELECT FROM pg_roles WHERE rolname = :'ai_agent_user') \gexec
SELECT format('CREATE DATABASE opspilot_ai_agent OWNER %I', :'ai_agent_user')
WHERE NOT EXISTS (SELECT FROM pg_database WHERE datname = 'opspilot_ai_agent') \gexec
REVOKE ALL ON DATABASE opspilot_ai_agent FROM PUBLIC;
SELECT format('GRANT CONNECT ON DATABASE opspilot_ai_agent TO %I', :'ai_agent_user') \gexec
\connect opspilot_ai_agent
REVOKE CREATE ON SCHEMA public FROM PUBLIC;
SELECT format('GRANT USAGE, CREATE ON SCHEMA public TO %I', :'ai_agent_user') \gexec
SQL
