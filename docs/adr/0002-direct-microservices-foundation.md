# ADR 0002: Adopt independent microservices directly

- Date: 2026-12-08
- Status: Accepted
- Supersedes: ADR 0001's modular-backend-first approach only. Its Maven/version decisions remain in force.

## Context and decision

The project owner explicitly chose independent microservices from the beginning
and supplied seven Spring Initializr applications. Adopt those applications as
independently executable and deployable Maven modules. Do not create a
`core-service` or a modular monolith. This replaces the earlier incremental
service-extraction strategy; it does not authorize business feature implementation.

| Application / spring.application.name | Default port | Runtime |
| --- | --- | --- |
| api-gateway | 8080 | Reactive Spring Cloud Gateway / Netty |
| identity-service | 8081 | Spring MVC / Tomcat |
| monitoring-service | 8082 | Spring MVC / Tomcat |
| incident-service | 8083 | Spring MVC / Tomcat |
| ai-agent-service | 8084 | Spring MVC / Tomcat, Ollama client |
| recovery-service | 8085 | Spring MVC / Tomcat |
| notification-service | 8086 | Spring MVC / Tomcat |

Each retains its own package, main entry point, configuration, tests and executable
JAR. There are no service-to-service dependencies or calls. The Maven reactor
coordinates builds; it does not require services to be deployed or started together.
Future contracts must be explicit rather than sharing another service's internals.

## Build and configuration

All children inherit `com.opspilot:opspilot:0.0.1-SNAPSHOT` through
`../../pom.xml`. Java 27, Boot 4.2.0, AI 2.1.0, Cloud 2026.0.0, UTF-8 and Enforcer
remain centralized. Each child opts into the managed Boot plugin for executable
JAR packaging. Root packaging stays `pom` without repackaging.

The root Maven 3.10.0 wrapper replaces generated child wrappers (3.10.2). Their
wrapper scripts are equivalent, apart from Windows line endings. Remove duplicated
child BOM imports and version properties; use the root for dependency governance.
No application starter is added to the root. Existing validation and test starters
remain in service modules.

The generated gateway's MVC dependency is replaced with Actuator, and its tests
use the WebFlux test starter. The reactive Gateway starter supplies WebFlux/Netty;
`spring.main.web-application-type=reactive` makes the runtime intent explicit.
See the [Gateway WebFlux starter documentation](https://docs.spring.io/spring-cloud-gateway/reference/5.0/spring-cloud-gateway-server-webflux/starter.html).
No gateway routes or discovery are configured.

Every service uses `application.yml`, its unique name/port, and exposes only
`/actuator/health` plus `/actuator/health/liveness` and `/actuator/health/readiness`.
Health details stay hidden. Standard environment overrides such as `SERVER_PORT`
allow independent deployments. Health currently means the application is running;
it does not demonstrate downstream availability or domain correctness.

Only the AI service includes the Ollama starter. Remove the generated Ollama
starters from recovery and notification to preserve the AI boundary and avoid
unnecessary dependencies. AI defaults to `http://localhost:11434`, overridable
through `OLLAMA_BASE_URL`, with chat `qwen3:4b` and embedding
`qwen3-embedding:0.6b`. Explicit `pull-model-strategy: never` prevents automatic
model downloads. No startup runner or health check invokes inference.
See [Ollama chat](https://docs.spring.io/spring-ai/reference/api/chat/ollama-chat.html)
and [embeddings](https://docs.spring.io/spring-ai/reference/api/embeddings/ollama-embeddings.html).
Model quality, tool calling and live inference remain unverified at this stage.

## Consequences and local workflow

This gives explicit process/deployment boundaries from the start, at the cost of
more configuration, eventual network failures, distributed transactions and
operational overhead. These costs are accepted for this project's distributed
systems objectives. It is not evidence of scalability or production readiness.

On the 16 GB M1 machine, build without Maven parallelism and start services one
at a time for smoke checks. Do not start all seven plus Ollama or infrastructure
by default. No database, messaging, caching, security, routing or AI workflows
are included in this foundation.

From the repository root:

```sh
./mvnw clean verify
./mvnw -pl services/identity-service -am package
java -Xmx384m -jar services/identity-service/target/identity-service-0.0.1-SNAPSHOT.jar
curl --fail http://localhost:8081/actuator/health
```

The example heap cap is for local foundation smoke tests, not a production sizing
recommendation. Each JAR can run without sibling source trees or running services.
Building a child still requires the root parent POM, or its published equivalent.
Use the root wrapper even for a selected module; do not regenerate child wrappers.

## Validation results (2026-12-08)

- `java --version` and `./mvnw --version`: Homebrew Java 27.0.1.0.3 and Maven 3.10.0.
- `./mvnw -B -ntp clean verify`: root plus all seven modules succeeded. Eight tests
  passed (one HTTP health/exposure test per application, plus the AI model-binding
  test). The AI test intercepts Ollama requests locally and asserts zero calls.
- All seven archives contain Boot's `JarLauncher`, a service-specific `Start-Class`,
  `application.yml` and Boot 4.2.0. No archive contains a sibling service JAR.
  Gateway resolves Gateway 5.1.0 from Cloud 2026.0.0 and has no MVC/Tomcat server;
  its validation dependency includes Tomcat's expression-language library only.
  Ollama 2.1.0 is present only in the AI application's runtime archive.
- Each packaged application was started independently, sequentially, on its
  assigned port 8080–8086 with `-Xms64m -Xmx384m` and loopback binding. For every
  application, health/liveness/readiness returned HTTP 200 with status `UP`, no
  component/details disclosure, and `/actuator/env` returned 404. Gateway startup
  confirmed Netty. All launched processes were stopped before moving on.
- The AI packaged smoke test overrode `OLLAMA_BASE_URL` with a local request-counting
  server and observed zero requests. No real model inference or model downloads
  were performed; live Ollama interaction remains outside this validation.
- All POMs passed XML parsing. Git whitespace and intended-file scope checks passed.

The first HTTP test assertion incorrectly expected health to contain only a
status; Actuator also lists configured probe groups. The assertion was corrected
to check status and absence of sensitive details while allowing group metadata,
and the complete build was rerun successfully. Initial sandbox attempts blocked
Maven cache locks and listening sockets; approved runs completed the checks.
Mockito emitted a non-failing dynamic-agent attachment warning on Java 27 during
tests. Future JDK upgrades should revisit explicit test-agent configuration.
Gateway also logs Hibernate Validator HV000271 for the upstream routes property's
container-level `@Valid` annotation. Startup and health remain successful; no
application routes were added, and no dependency versions were changed to hide it.
These results establish foundation build/startup compatibility, not business
functionality, production hardening, capacity or AI model quality.
