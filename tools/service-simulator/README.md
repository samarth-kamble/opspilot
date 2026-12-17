# OpsPilot service failure simulator

This standalone Java 27 and Spring Boot MVC application emulates Payment, Order
and Inventory health endpoints on `127.0.0.1:8090`. It inherits version and
plugin management from the repository Maven parent. Its POM is outside the
production reactor. Application code is under `src/main`, with unit and HTTP
integration tests under `src/test`. It stores state only in memory.

Build and start the simulator from the repository root.

```sh
./mvnw -B -ntp -f tools/service-simulator/pom.xml clean verify
java -jar tools/service-simulator/target/service-simulator-0.0.1-SNAPSHOT.jar
```

The port can be overridden with `--server.port=8091`. The IPv4 loopback bind
is enforced. Control requests must use `127.0.0.1` or `localhost`, and browser
requests with an Origin header are rejected. The tool has no Gateway route.

## Endpoints

| Method and path | Behavior |
| --- | --- |
| GET /health | Simulator liveness, independent of scenarios |
| GET or HEAD /services/{service}/health | One health attempt for `payment`, `order` or `inventory` |
| GET /control/services | List the three services and their current settings |
| GET /control/services/{service} | Read settings, request count and next sequence index |
| PUT /control/services/{service}/scenario | Apply a scenario and restart its sequence, preserving the request count |
| POST /control/services/{service}/reset | Restore HEALTHY, reset counters and restart the sequence |

GET probes return `{"status":"UP"}` for 200 or `{"status":"DOWN"}` for
simulated 500 and 503 responses. HEAD probes advance sequence and counters
without a body. Counters include delayed attempts rejected due to saturation.
Control updates accept fixed-length JSON up to 4096 bytes. Reset accepts an
empty body. Invalid input, unknown services and capacity errors return
ProblemDetail responses.

| Scenario | Settings and behavior |
| --- | --- |
| HEALTHY | Immediate 200. Use it to initiate recovery |
| INTERNAL_ERROR | Immediate 500 |
| UNAVAILABLE | Immediate 503 |
| SLOW | `delayMs` from 1 to 5000, followed by 200 |
| TIMEOUT | `delayMs` from 31000 to 35000, above the executor's 30000 ms ceiling. A client still waiting receives 200 |
| INTERMITTENT | Repeat a 2–16 entry `sequence` made of HEALTHY, INTERNAL_ERROR and UNAVAILABLE. Include at least one success and one failure |

```sh
simulator=http://127.0.0.1:8090
curl -fsS "$simulator/health"
curl -iI "$simulator/services/order/health"
curl -fsS "$simulator/control/services"

curl -fsS -X PUT "$simulator/control/services/payment/scenario" \
  -H 'Content-Type: application/json' -d '{"scenario":"INTERNAL_ERROR"}'
curl -fsS -X PUT "$simulator/control/services/order/scenario" \
  -H 'Content-Type: application/json' \
  -d '{"scenario":"INTERMITTENT","sequence":["HEALTHY","UNAVAILABLE","HEALTHY"]}'
curl -fsS -X PUT "$simulator/control/services/inventory/scenario" \
  -H 'Content-Type: application/json' -d '{"scenario":"SLOW","delayMs":400}'
curl -fsS -X POST "$simulator/control/services/payment/reset"
```

## Monitor the simulator locally

1. Map the exact name `simulator.example.test` to IPv4 loopback on the
   host running Monitoring. For host-native development, add the following
   entry to `/etc/hosts` and ensure the name has only loopback answers.

   ```text
   127.0.0.1 simulator.example.test
   ```

2. Start the existing local Identity Service with its usual database, signing
   keys and distinct service credential. Export Monitoring's database
   credentials and URL as documented in ADR 0012. Use the same
   `IDENTITY_MONITORING_SERVICE_TOKEN` in Identity and Monitoring.

   ```sh
   docker compose up -d postgres
   # Run provisioning if the dedicated Monitoring database is absent.
   sh infrastructure/docker/postgres/provision-monitoring.sh

   SPRING_PROFILES_ACTIVE=local-dev \
   MONITORING_CHECK_DEVELOPMENT_ALLOWLIST=simulator.example.test:8090 \
   MONITORING_SCHEDULER_ENABLED=true \
   MONITORING_SCHEDULER_CONCURRENCY=3 \
     ./mvnw -B -ntp -pl services/monitoring-service spring-boot:run
   ```

   The allowlist accepts comma-separated exact DNS host and explicit port
   pairs. Use just `simulator.example.test:8090` here, without a scheme or
   path. The health check URL uses the DNS name, since Monitoring rejects IP
   literals and localhost aliases. Keep the allowlist unset outside
   `local-dev` and `test`. The default scheduler setting is disabled.

3. Export a valid Identity bearer token for an active test organization where
   you have the OWNER role as `MONITORING_ACCESS_TOKEN`. Register the three
   simulated applications directly with Monitoring.

   ```sh
   monitoring=http://127.0.0.1:8082/api/v1/services
   for service in payment order inventory; do
     curl -fsS -X POST "$monitoring" -H "Authorization: Bearer $MONITORING_ACCESS_TOKEN" \
       -H 'Content-Type: application/json' \
       -d "{\"name\":\"$service simulator\",\"slug\":\"simulator-$service\",\"environment\":\"TEST\",\"serviceType\":\"HTTP_API\"}"
     printf '\n'
   done
   ```

   Run the following for each service with the returned ID, setting
   `service` to its matching name. Before configuring the endpoint,
   `GET /{id}/health` returns UNKNOWN.

   ```sh
   service=payment
   service_id='<returned payment ID>'
   curl -fsS -X PUT "$monitoring/$service_id/health-check" \
     -H "Authorization: Bearer $MONITORING_ACCESS_TOKEN" -H 'Content-Type: application/json' \
     -d "{\"endpointUrl\":\"http://simulator.example.test:8090/services/$service/health\",\"method\":\"GET\",\"expectedStatusMin\":200,\"expectedStatusMax\":200,\"intervalSeconds\":10,\"timeoutMs\":1500,\"failureThreshold\":2,\"recoveryThreshold\":2}"
   ```

4. With HEALTHY set, wait for an accepted observation. Switch payment to
   INTERNAL_ERROR or UNAVAILABLE and inspect consecutive DEGRADED and DOWN
   observations. Set it back to HEALTHY and verify that the first success
   leaves it DOWN and the second restores HEALTHY. On inventory, try SLOW
   with 400 ms, then TIMEOUT with 31000 ms. Check `responseTimeMs` and the
   TIMEOUT error in history. Use the scenario commands above, substituting
   `{"scenario":"TIMEOUT","delayMs":31000}` for the timeout.

   ```sh
   curl -fsS "$monitoring/$service_id/health" -H "Authorization: Bearer $MONITORING_ACCESS_TOKEN"
   curl -fsS "$monitoring/$service_id/health/history?size=20" \
     -H "Authorization: Bearer $MONITORING_ACCESS_TOKEN"
   ```

5. Use `POST /{id}/pause` and `POST /{id}/resume` to stop and resume the
   checks. Deactivate the three demo registrations with
   `DELETE /api/v1/services/{id}` using the same bearer credential. Deactivation
   retains history. Stop Monitoring and the simulator with Ctrl-C. Remove
   the demo hosts entry and unset the demo environment variables. Keep any
   shared local database volumes.

## Automated verification

After building the simulator JAR, run the Monitoring suite and opt-in
end-to-end tests from the repository root with Docker available.

```sh
OPSPILOT_SIMULATOR_JAR="$PWD/tools/service-simulator/target/service-simulator-0.0.1-SNAPSHOT.jar" \
  ./mvnw -B -ntp -pl services/monitoring-service -am clean verify
git diff --check
```

The tests launch the packaged simulator on an ephemeral port, use an isolated
schema in disposable PostgreSQL and use controlled Identity and DNS fixtures.
The DNS fixture supplies loopback answers to the real destination policy
and pinned HTTP transport, so the automated suite needs no hosts-file edits
or external websites. The tests bring selected due timestamps forward to
avoid waiting a full interval. Scheduler polling, claim, HTTP execution,
persistence and management API requests are real. The default-policy test
checks that the same endpoint is rejected before a connection.

State is lost when the simulator stops. Four delayed requests can wait at a
time. Further delayed requests receive 503 while control requests remain
available. A disconnected request can occupy a delay slot until the server
detects the disconnect or the bounded wait ends. The simulator has no TLS or
remote operation mode. Production load and deployment checks are out of scope.
