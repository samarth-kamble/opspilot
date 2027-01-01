# Provision the AI Agent database

Use the existing Compose PostgreSQL instance. The AI Agent Service owns
`opspilot_ai_agent`. Its dedicated application role runs Flyway and connects
at runtime. PostgreSQL is required for startup. Ollama can be offline.

From the repository root, with the existing Compose PostgreSQL settings in
place, start PostgreSQL and export the agent settings:

```sh
docker compose up -d --wait postgres
export AI_AGENT_DB_USER=opspilot_ai_agent_app
export AI_AGENT_DB_URL=jdbc:postgresql://localhost:5432/opspilot_ai_agent
# Export AI_AGENT_DB_PASSWORD securely before continuing.
sh infrastructure/docker/postgres/provision-ai-agent.sh
./mvnw -B -ntp -pl services/ai-agent-service -am package -DskipTests
java -jar services/ai-agent-service/target/ai-agent-service-0.0.1-SNAPSHOT.jar
```

Use a distinct application password and retain it securely for subsequent
runs. Provisioning serializes creation, preserves existing role passwords,
and refuses administrative roles, shared database owners and ownership changes.
Database grants are scoped to the agent database.

Check `http://localhost:8084/actuator/health/readiness`. Startup applies agent
migrations and validates the schema. The existing local backend launcher
continues to start only the Phase 3 services and simulator.

Run focused integration verification with Docker available:

```sh
./mvnw -B -ntp -pl services/ai-agent-service -am clean verify
```
