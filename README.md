# OpsPilot

## Local development

Use Docker Compose, Java 27, Node 24 and the repository-pinned pnpm version.
Install the frontend dependencies once with `pnpm install --frozen-lockfile`.

Keep your root `.env` or create it from `.env.example`. Set the PostgreSQL
administrator password and the dedicated Identity, Monitoring and Incident database
users and passwords. For an existing database, use its current credentials.
Set three distinct internal service tokens in `IDENTITY_GATEWAY_SERVICE_TOKEN`,
`IDENTITY_MONITORING_SERVICE_TOKEN` and `IDENTITY_INCIDENT_SERVICE_TOKEN`.
Generate each token separately with `openssl rand -hex 32`.

Configure `IDENTITY_JWT_PRIVATE_KEY` and `IDENTITY_JWT_PUBLIC_KEY` as file
references to a matching RSA PEM pair. For a fresh setup without keys, run
`sh infrastructure/scripts/generate-identity-keys.sh`. Keep credentials and
private keys out of Git.

Run these commands in separate terminals from the repository root.

```sh
pnpm dev:backend
pnpm dev:web
```

The backend launcher starts PostgreSQL, Redis, Kafka and Mailpit in the existing
local Compose project. It checks readiness, provisions missing databases and
topics, and packages the requested JARs with tests skipped when its build inputs
or artifacts change. It reads supported settings from `.env` as data. Exported
environment variables take precedence.

| Service | Local URL |
| --- | --- |
| Next.js | http://localhost:3000 |
| API Gateway | http://localhost:8080 |
| Identity | http://localhost:8081 |
| Monitoring | http://localhost:8082 |
| Incident | http://localhost:8083 |
| Java service simulator | http://localhost:8090 |
| Mailpit UI | http://localhost:8025 by default |

The backend launcher uses the `local-dev` profile and enables Monitoring
scheduling, alert processing and Kafka publication, plus Incident consumption
and inbox processing. To register simulator targets for Monitoring, follow the
[simulator guide](tools/service-simulator/README.md) to map
`simulator.example.test` to IPv4 loopback.

Both launchers bind their applications to loopback, reject occupied application
ports and prefix logs with the process name. Ctrl+C stops the application processes
started by that command. Compose stays up and existing data and credentials are
preserved. The web launcher retains the app's environment settings and sets
the browser API URL to the local Gateway.
