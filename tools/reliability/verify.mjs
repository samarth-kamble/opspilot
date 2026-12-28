import assert from 'node:assert/strict'
import fs from 'node:fs'
import path from 'node:path'
import { randomUUID } from 'node:crypto'
import { fileURLToPath } from 'node:url'
import { DisposableEnvironment, listenUrl, secret } from './environment.mjs'

assert.equal(process.argv[2], '--disposable', 'Run with --disposable to create a private fault environment')
const postgresOnly = process.argv[3] === '--postgres-only'
const phase3Smoke = process.argv[3] === '--phase3-smoke'
assert.equal(process.argv.length, postgresOnly || phase3Smoke ? 4 : 3,
  'External service endpoints and container arguments are unsupported')
process.chdir(fileURLToPath(new URL('../../', import.meta.url)))

function bounded(name, fallback, low, high) {
  const value = Number(process.env[name] ?? fallback)
  assert(Number.isInteger(value) && value >= low && value <= high, 'Invalid ' + name)
  return value
}

const load = { workers: bounded('OPSPILOT_LOAD_WORKERS', 6, 1, 10), rounds: bounded('OPSPILOT_LOAD_ROUNDS', 8, 1, 25) }
const env = new DisposableEnvironment()
const ports = {}
const settings = {}
let monitoring, incident, identity, gateway
const evidence = (stage, values = {}) => console.log('PASS', stage, JSON.stringify(values))
const inspect = (db, query) => env.sql(db, query)
const count = (db, query) => Number(inspect(db, query))
const timestamp = () => performance.now()
const elapsed = start => Math.round(timestamp() - start)
const quote = id => {
  assert.match(id, /^[0-9a-f-]{36}$/)
  return "'" + id + "'"
}
const api = '/api/v1'
let watchdog
const stop = () => { env.aborted = true }
for (const signal of ['SIGINT', 'SIGTERM']) process.on(signal, stop)

async function start(name, role = name, extra = {}) {
  return env.start(name, ports[role], { ...settings[name], ...extra }, role === name ? '' : '-' + role)
}

async function request(workspace, method, url, body, { port = ports['api-gateway'], timeout = 4500 } = {}) {
  assert(env.ports.has(port))
  const began = timestamp()
  const response = await fetch(listenUrl(port) + url, {
    method, signal: AbortSignal.timeout(timeout),
    headers: { ...(workspace?.token ? { Authorization: 'Bearer ' + workspace.token } : {}),
      ...(body ? { 'Content-Type': 'application/json' } : {}) },
    body: body ? JSON.stringify(body) : undefined,
  })
  const text = await response.text()
  return { status: response.status, headers: response.headers, text,
    data: text && response.headers.get('content-type')?.includes('json') ? JSON.parse(text) : null,
    ms: elapsed(began) }
}

async function known(workspace, method, url, body, expected) {
  const result = await request(workspace, method, api + url, body)
  assert.equal(result.status, expected ?? 200, method + ' ' + url)
  return result.data
}

async function workspace(name) {
  const credentials = { email: randomUUID() + '@example.test', password: secret() }
  await known(null, 'POST', '/auth/register', { ...credentials, name }, 201)
  const client = { credentials, token: (await known(null, 'POST', '/auth/login', credentials)).accessToken }
  const org = await known(client, 'POST', '/organizations', { name, slug: name }, 201)
  client.organization = org.id
  client.token = (await known(client, 'POST', '/organizations/' + org.id + '/activate')).accessToken
  return client
}

async function register(workspace, slug) {
  const service = await known(workspace, 'POST', '/services', {
    name: slug, slug, environment: 'TEST', serviceType: 'HTTP_API',
  }, 201)
  return service.id
}

async function configure(workspace, service, target, timeoutMs = 1500) {
  await known(workspace, 'PUT', '/services/' + service + '/health-check', {
    endpointUrl: 'http://simulator.example.test:' + ports['service-simulator'] + '/services/' + target + '/health',
    method: 'GET', expectedStatusMin: 200, expectedStatusMax: 200, intervalSeconds: 10, timeoutMs,
    failureThreshold: 1, recoveryThreshold: 1,
  })
}

async function scenario(target, value, fields = {}) {
  const response = await request(null, 'PUT', '/control/services/' + target + '/scenario',
    { scenario: value, ...fields }, { port: ports['service-simulator'] })
  assert.equal(response.status, 200)
}

function outbox(service, type = 'ALERT_OPENED') {
  const raw = inspect('monitoring', `SELECT jsonb_build_object('id',event_id,'episode',aggregate_id,'attempts',attempts,
    'fence',fencing_token,'leased',lease_owner IS NOT NULL,'status',publication_status,
    'failure',failure_category,'at',occurred_at,'eligible',next_attempt_at>=created_at)
    FROM alert_outbox WHERE service_id=${quote(service)} AND event_type='${type}' ORDER BY created_at DESC LIMIT 1`)
  return raw ? JSON.parse(raw) : null
}

function inbox(id) {
  const raw = inspect('incident', `SELECT jsonb_build_object('status',processing_status,'disposition',disposition,
    'attempts',attempts,'quarantined',quarantined_at,'offset',kafka_offset,'received',received_at,'processed',processed_at)
    FROM alert_event_inbox WHERE event_id=${quote(id)}`)
  return raw ? JSON.parse(raw) : null
}

function observations(service) {
  return count('monitoring', 'SELECT count(*) FROM health_check_results WHERE service_id=' + quote(service))
}

function linkCount(alert, organization) {
  return count('incident', 'SELECT count(*) FROM incident_alerts WHERE alert_id=' + quote(alert)
    + ' AND organization_id=' + quote(organization))
}

function linkIncident(alert, organization) {
  return inspect('incident', 'SELECT incident_id FROM incident_alerts WHERE alert_id=' + quote(alert)
    + ' AND organization_id=' + quote(organization))
}

function snapshot(process, ...names) {
  // JMX metrics are enabled only on the disposable JVMs and attached locally.
  let details
  try {
    details = env.run(env.java, ['--add-modules', 'jdk.attach', 'tools/reliability/MetricSnapshot.java',
      String(process.child.pid), env.id, ...names])
  } catch (failure) {
    console.log('BLOCKED local metric snapshot', names.join(','), String(failure.stderr ?? '').split('\n')[0])
    return ''
  }
  const compact = details.split('\n').map(line => {
    const value = line.match(/(?:value|VALUE)=([\d.Ee+\-Na]+)(?=[,}\]])/)
    return value ? line.split('=')[0] + '=' + value[1] : line
  }).join(' ')
  console.log('METRICS', compact.slice(0, 1400))
  return compact
}

function offsets() {
  const described = env.kafkaCommand('kafka-consumer-groups.sh', ['--describe', '--group', env.group])
  const rows = described.split('\n').map(line => line.trim().split(/\s+/))
    .filter(columns => columns[0] === env.group && columns[1] === env.topic && /^\d+$/.test(columns[3]))
  return Object.fromEntries(rows.map(row => [row[2], Number(row[3])]))
}

function caughtUp() {
  const lines = env.kafkaCommand('kafka-consumer-groups.sh', ['--describe', '--group', env.group])
    .split('\n').map(line => line.trim().split(/\s+/))
    .filter(columns => columns[0] === env.group && columns[1] === env.topic)
  return lines.length > 0 && lines.every(columns => columns[4] === '0' || columns[3] === columns[4])
}

function fixture(workspace, service, type, alertId = randomUUID(), severity = 'HIGH') {
  const event = JSON.parse(fs.readFileSync('docs/contracts/alert-lifecycle/v1/' + type + '.json', 'utf8'))
  Object.assign(event, { eventId: randomUUID(), organizationId: workspace.organization, aggregateId: alertId })
  Object.assign(event.payload, { serviceId: service, alertId, severity })
  return event
}

function send(...events) {
  const lines = events.map(event => event.organizationId + ':' + event.payload.serviceId + '|' + JSON.stringify(event))
  env.run('docker', ['exec', '-i', env.owned(env.kafka), '/opt/kafka/bin/kafka-console-producer.sh',
    '--bootstrap-server', 'localhost:29092', '--topic', env.topic,
    '--property', 'parse.key=true', '--property', 'key.separator=|'], {}, lines.join('\n') + '\n')
}

function processed(id) { return inbox(id)?.status === 'PROCESSED' }

async function setup() {
  for (const name of ['api-gateway', 'identity-service', 'monitoring-service', 'incident-service', 'service-simulator',
    'monitoring-replica', 'incident-replica']) ports[name] = await env.port()
  await env.infra()
  const gatewayToken = { IDENTITY_GATEWAY_SERVICE_TOKEN: secret() }
  const monitoringToken = { IDENTITY_MONITORING_SERVICE_TOKEN: secret() }
  const incidentToken = { IDENTITY_INCIDENT_SERVICE_TOKEN: secret() }
  const redis = { REDIS_HOST: '127.0.0.1', REDIS_PORT: env.redisPort }
  const kafka = { KAFKA_BOOTSTRAP_SERVERS: '127.0.0.1:' + env.kafkaPort, ALERT_LIFECYCLE_TOPIC: env.topic,
    ALERT_LIFECYCLE_DLT_TOPIC: env.topic + '.dlt', INCIDENT_KAFKA_GROUP_ID: env.group }
  const jmx = { SPRING_JMX_ENABLED: 'true', MANAGEMENT_ENDPOINTS_JMX_EXPOSURE_INCLUDE: 'health,metrics',
    OPERATIONS_SAMPLE_MS: '5000' }
  const identityUrl = listenUrl(ports['identity-service'])
  settings['service-simulator'] = {}
  settings['identity-service'] = { ...env.db.identity, ...gatewayToken, ...monitoringToken, ...incidentToken, ...redis,
    IDENTITY_JWT_PRIVATE_KEY: 'file:' + path.join(env.dir, 'private.pem'),
    IDENTITY_JWT_PUBLIC_KEY: 'file:' + path.join(env.dir, 'public.pem') }
  settings['monitoring-service'] = { ...env.db.monitoring, ...monitoringToken, ...kafka, ...jmx,
    MONITORING_IDENTITY_URL: identityUrl, MONITORING_ALERT_PROCESSOR_ENABLED: 'true',
    MONITORING_KAFKA_PRODUCER_ENABLED: 'true', MONITORING_SCHEDULER_ENABLED: 'true',
    MONITORING_CHECK_DEVELOPMENT_ALLOWLIST: 'simulator.example.test:' + ports['service-simulator'],
    MONITORING_OUTBOX_LEASE_SECONDS: '15', MONITORING_OUTBOX_RETRY_INITIAL_MS: '1000',
    MONITORING_OUTBOX_RETRY_MAX_MS: '3000',
    SPRING_APPLICATION_JSON: JSON.stringify({ spring: { kafka: { producer: { properties: {
      'max.block.ms': 2000, 'delivery.timeout.ms': 4000, 'request.timeout.ms': 1500,
    } } } } }) }
  settings['incident-service'] = { ...env.db.incident, ...incidentToken, ...kafka, ...jmx,
    INCIDENT_IDENTITY_URL: identityUrl, INCIDENT_MONITORING_URL: listenUrl(ports['monitoring-service']),
    INCIDENT_KAFKA_CONSUMER_ENABLED: 'true', INCIDENT_INBOX_PROCESSOR_ENABLED: 'true',
    INCIDENT_INBOX_QUARANTINE_ENABLED: 'true', INCIDENT_INBOX_QUARANTINE_ATTEMPTS: '2',
    INCIDENT_KAFKA_RETRY_INITIAL_MS: '200', INCIDENT_KAFKA_RETRY_MAX_MS: '500',
  }
  settings['api-gateway'] = { ...gatewayToken, ...redis, ...jmx, GATEWAY_IDENTITY_URL: identityUrl,
    GATEWAY_MONITORING_URL: listenUrl(ports['monitoring-service']), GATEWAY_INCIDENT_URL: listenUrl(ports['incident-service']),
    GATEWAY_USER_LIMIT: '2000', GATEWAY_JWKS_LIMIT: '3', GATEWAY_CONNECT_TIMEOUT_MS: '600',
    GATEWAY_VALIDATION_TIMEOUT_MS: '800', GATEWAY_RESPONSE_TIMEOUT_MS: '2500',
    HTTP_RESILIENCE_WINDOW: '4', HTTP_RESILIENCE_MIN_CALLS: '2',
    HTTP_RESILIENCE_OPEN_MS: '3500', HTTP_RESILIENCE_HALF_OPEN_CALLS: '1' }
  if (phase3Smoke) {
    Object.assign(settings['monitoring-service'], {
      MONITORING_METADATA_CACHE_ENABLED: 'true',
      MONITORING_CACHE_REDIS_HOST: '127.0.0.1',
      MONITORING_CACHE_REDIS_PORT: env.redisPort,
    })
    settings['incident-service'].INCIDENT_INBOX_QUARANTINE_ENABLED = 'false'
  }
  await start('service-simulator')
  identity = await start('identity-service')
  monitoring = await start('monitoring-service')
  incident = await start('incident-service')
  gateway = await start('api-gateway')
  evidence('isolated topology ready', { ports, broker: 'Kafka 4.1.1', topic: env.topic, group: env.group })
}

async function smoke(first, second, service) {
  const servicePath = '/services/' + service
  const key = 'opspilot:monitoring:metadata:v1:' + first.organization + ':' + service
  const redis = (...args) => env.run('docker', ['exec', env.owned(env.redis), 'redis-cli', ...args])
  assert.equal(redis('EXISTS', key), '0')
  const metadata = await known(first, 'GET', servicePath)
  assert.equal(metadata.organizationId, first.organization)
  const ttl = Number(redis('PTTL', key))
  assert(ttl > 0 && ttl <= 35000)
  assert.deepEqual(await known(first, 'GET', servicePath), metadata)
  const hits = snapshot(monitoring, 'monitoring.metadata.cache.outcomes')
  assert.match(hits, /monitoring\.metadata\.cache\.outcomes=/)
  assert.equal((await request(null, 'GET', api + servicePath)).status, 401)
  assert.equal((await request(second, 'GET', api + servicePath)).status, 404)
  assert.equal(redis('EXISTS', 'opspilot:monitoring:metadata:v1:' + second.organization + ':' + service), '0')
  await known(first, 'PATCH', servicePath, { name: 'Verified metadata update' })
  assert.equal(redis('EXISTS', key), '0')
  assert.equal((await known(first, 'GET', servicePath)).name, 'Verified metadata update')
  evidence('cache enabled, tenant-scoped entry, TTL, authorization and invalidation', { ttlMs: ttl })

  await configure(first, service, 'payment')
  await env.until('healthy baseline', async () => (await known(first, 'GET', servicePath + '/health')).status === 'HEALTHY')
  await scenario('payment', 'UNAVAILABLE')
  await env.until('simulated outage, alert publication and inbox processing', () => {
    const event = outbox(service)
    return event?.status === 'PUBLISHED' && processed(event.id)
  })
  const published = outbox(service)
  const alerts = (await known(first, 'GET', '/alerts?serviceId=' + service)).items
  assert.equal(alerts.length, 1)
  assert.equal(alerts[0].id, published.episode)
  assert.equal(alerts[0].status, 'FIRING')
  assert.equal(inbox(published.id).disposition, 'CREATED')
  const incidents = (await known(first, 'GET', '/incidents?source=ALERT_CORRELATION')).items
  assert.equal(incidents.length, 1)
  const incidentPath = '/incidents/' + incidents[0].id
  const links = (await known(first, 'GET', incidentPath + '/alerts')).items
  assert.equal(links.length, 1)
  assert.equal(links[0].alertId, published.episode)
  assert.equal(links[0].serviceId, service)
  assert((await known(first, 'GET', incidentPath + '/timeline')).items
    .some(event => event.eventType === 'ALERT_LINKED' && event.actorType === 'SYSTEM'))
  assert.equal((await request(second, 'GET', api + incidentPath)).status, 404)
  assert.equal((await request(second, 'GET', api + '/alerts/' + published.episode)).status, 404)
  evidence('simulator outage, Kafka and inbox processing, one correlated incident and cross-tenant denial')

  await scenario('payment', 'HEALTHY')
  await env.until('simulator recovery resolution published and processed', () => {
    const event = outbox(service, 'ALERT_RESOLVED')
    return event?.status === 'PUBLISHED' && processed(event.id)
  })
  assert.equal((await known(first, 'GET', '/alerts/' + published.episode)).status, 'RESOLVED')
  assert.equal((await known(first, 'GET', incidentPath)).status, 'OPEN')
  assert((await known(first, 'GET', incidentPath + '/timeline')).items
    .some(event => event.eventType === 'ALERT_RESOLUTION_RECORDED' && event.message.includes('SERVICE_RECOVERED')))
  const resolved = await known(first, 'PATCH', incidentPath + '/status',
    { status: 'RESOLVED', resolutionSummary: 'Confirmed simulator recovery' })
  assert.equal(resolved.status, 'RESOLVED')
  const revoked = await request(first, 'POST', api + '/auth/logout-all')
  assert.equal(revoked.status, 204)
  assert.equal((await request(first, 'GET', api + servicePath)).status, 401)
  evidence('simulator recovery evidence, manual incident resolution and live session revocation')
}

async function kafkaOutage(first, payment) {
  await configure(first, payment, 'payment')
  await env.until('initial successful observation', () => observations(payment) > 0)
  const before = observations(payment)
  env.pause(env.kafka)
  await scenario('payment', 'UNAVAILABLE')
  const failed = await env.until('durable outbox retry with broker paused', () => {
    const event = outbox(payment)
    return event?.status === 'PENDING' && event.failure ? event : null
  }, 40000)
  assert(failed.attempts >= 1 && failed.attempts <= 6 && failed.eligible)
  assert(observations(payment) > before)
  assert.equal(count('monitoring', 'SELECT count(*) FROM alerts WHERE service_id=' + quote(payment)), 1)
  await known(first, 'GET', '/incidents')
  assert.equal((await known(first, 'GET', '/services/' + payment + '/health')).status, 'DOWN')
  snapshot(monitoring, 'monitoring.outbox.relay.publication.failures', 'monitoring.outbox.pending.age.seconds',
    'monitoring.outbox.retry.backlog')
  const claimed = await env.until('live outbox claim before SIGKILL', () => {
    const event = outbox(payment)
    return event?.leased && event.status === 'PENDING' ? event : null
  }, 25000, 100)
  await env.crash(monitoring)
  const abandoned = outbox(payment)
  assert.equal(abandoned.status, 'PENDING')
  assert(abandoned.leased)
  assert.equal(abandoned.fence, claimed.fence)
  const restoredAt = timestamp()
  env.unpause(env.kafka)
  monitoring = await start('monitoring-service')
  await env.until('published and processed after broker recovery', () =>
    outbox(payment)?.status === 'PUBLISHED' && processed(failed.id), 50000)
  const recovered = outbox(payment)
  assert.equal(recovered.id, failed.id)
  assert(recovered.fence > claimed.fence)
  assert.equal(linkCount(failed.episode, first.organization), 1)
  const receipt = inbox(failed.id)
  evidence('Kafka outage, continued observations, bounded retry and SIGKILL outbox reclaim', {
    pendingAttempts: failed.attempts, attemptsBeforeKill: claimed.attempts, reclaimedFence: recovered.fence,
    backlogRecoveryMs: elapsed(restoredAt), alertToIncidentMs: Date.parse(receipt.processed) - Date.parse(recovered.at),
  })
  snapshot(monitoring, 'monitoring.outbox.reclaimed', 'monitoring.outbox.claims.expired', 'monitoring.outbox.retry.backlog')
  return recovered
}

async function healthCrash(second, order) {
  await scenario('order', 'SLOW', { delayMs: 5000 })
  await configure(second, order, 'order', 7000)
  const lease = () => {
    const value = inspect('monitoring', 'SELECT active_execution_id,fencing_token FROM health_check_configs WHERE service_id=' + quote(order))
    const [id, fence] = value.split('|')
    return { id, fence: Number(fence) }
  }
  const active = await env.until('active scheduled probe before SIGKILL', () => {
    const claim = lease()
    return claim.id ? claim : null
  }, 25000, 100)
  await env.crash(monitoring)
  assert.equal(lease().id, active.id)
  const began = timestamp()
  await scenario('order', 'HEALTHY')
  monitoring = await start('monitoring-service')
  return async () => {
    await env.until('expired probe recovered by replacement worker', () => observations(order) >= 1, 60000)
    assert(lease().fence > active.fence)
    assert.equal(count('monitoring', 'SELECT count(*) FROM health_check_results WHERE execution_id=' + quote(active.id)), 0)
    evidence('SIGKILL health lease recovery', { workerRecoveryMs: elapsed(began), newFence: lease().fence })
  }
}

async function redisFailure(first) {
  env.pause(env.redis)
  const edge = await request(first, 'GET', api + '/services')
  assert.equal(edge.status, 503)
  assert(edge.headers.has('retry-after'))
  const login = await request(null, 'POST', api + '/auth/login', first.credentials, { port: ports['identity-service'] })
  assert.equal(login.status, 503)
  env.unpause(env.redis)
  await env.until('Gateway Redis recovery', async () => (await request(first, 'GET', api + '/services')).status === 200)
  await env.until('Identity Redis recovery', async () => (await request(null, 'POST', api + '/auth/login', first.credentials,
    { port: ports['identity-service'] })).status === 200)
  evidence('Redis outage failed closed for Gateway quotas and direct Identity login')
}

async function httpFailure(first) {
  await env.crash(incident)
  const statuses = []
  await env.until('Gateway Incident circuit opens', async () => {
    const response = await request(first, 'GET', api + '/incidents')
    statuses.push(response.status)
    return response.status === 503 && response.headers.has('retry-after')
  }, 12000, 100)
  assert(statuses.includes(502) || statuses.includes(504))
  await known(first, 'GET', '/services')
  snapshot(gateway, 'opspilot.http.dependency.state', 'opspilot.http.dependency.outcomes')
  incident = await start('incident-service')
  await env.until('Gateway half-open Incident recovery', async () => (await request(first, 'GET', api + '/incidents')).status === 200)
  await env.crash(identity)
  const denied = await request(first, 'GET', api + '/incidents')
  assert.equal(denied.status, 503)
  assert.match(denied.text, /validation is unavailable/i)
  identity = await start('identity-service')
  await env.until('Identity recovery with original scoped access', async () =>
    (await request(first, 'GET', api + '/incidents')).status === 200)
  const jwks = await Promise.all(Array.from({ length: 4 }, () => request(null, 'GET', '/.well-known/jwks.json')))
  assert(jwks.some(result => result.status === 429 && result.headers.has('retry-after')))
  evidence('HTTP isolation, automatic route recovery, unavailable Identity and existing 429', { sourceStatuses: statuses })
}

async function postgresFailure(first, second, order) {
  const event = fixture(second, order, 'opened', undefined, 'HIGH')
  const before = offsets()
  inspect('incident', "ALTER ROLE opspilot_incident_app NOLOGIN; SELECT pg_terminate_backend(pid) FROM pg_stat_activity WHERE usename='opspilot_incident_app'")
  try {
    send(event)
    await env.until('consumer stopped after actual PostgreSQL access interruption', () =>
      fs.readFileSync(incident.filename, 'utf8').includes('event_id=' + event.eventId + ' outcome=stopped'), 125000)
    assert.deepEqual(offsets(), before)
    assert.equal(inbox(event.eventId), null)
    assert.equal(linkCount(event.aggregateId, second.organization), 0)
    await known(first, 'GET', '/services')
    const blocked = await request(second, 'GET', api + '/incidents')
    assert([500, 503, 504].includes(blocked.status))
    assert.doesNotMatch(blocked.text, /opspilot_incident_app|hikari|jdbc|SQLException/i)
    const metrics = snapshot(incident, 'incident.inbox.consumer.state', 'incident.inbox.consumer.lag.max',
      'incident.inbox.retries.exhausted')
    assert.match(metrics, /incident\.inbox\.consumer\.state=1(?:\.0)?(?: |$)/,
      'Stopped listener gauge must remain current during the database interruption')
  } finally {
    inspect('incident', 'ALTER ROLE opspilot_incident_app LOGIN')
  }
  await env.crash(incident)
  incident = await start('incident-service', 'incident-service', { INCIDENT_INBOX_PROCESSOR_ENABLED: 'false' })
  await env.until('replayed receipt commits before business processing', () => inbox(event.eventId)?.status === 'PENDING', 45000)
  assert.notDeepEqual(offsets(), before)
  await env.crash(incident)
  assert.equal(inbox(event.eventId).status, 'PENDING')
  incident = await start('incident-service')
  await env.until('restarted inbox processes pending durable event', () => processed(event.eventId))
  assert.equal(linkCount(event.aggregateId, second.organization), 1)
  evidence('isolated Incident database access loss, unchanged Kafka offsets, durable pending inbox SIGKILL recovery')
}

async function projectionRollback(first) {
  const service = await register(first, 'inventory')
  const condition = 'CHECK (service_id <> ' + quote(service) + " OR event_type <> 'ALERT_OPENED') NOT VALID"
  inspect('monitoring', 'ALTER TABLE alert_outbox ADD CONSTRAINT op123_fail_opening ' + condition)
  try {
    await scenario('inventory', 'UNAVAILABLE')
    await configure(first, service, 'inventory')
    await env.until('transition retry after injected opening failure', () => count('monitoring',
      'SELECT count(*) FROM health_transition_events WHERE service_id=' + quote(service)
      + " AND processed_at IS NULL AND failure_category IS NOT NULL") === 1)
    assert.equal(count('monitoring', 'SELECT count(*) FROM alerts WHERE service_id=' + quote(service)), 0)
    assert.equal(outbox(service), null)
    assert(observations(service) > 0)
  } finally { inspect('monitoring', 'ALTER TABLE alert_outbox DROP CONSTRAINT op123_fail_opening') }
  await env.until('alert projection and publication recover together', () => {
    const recovered = outbox(service)
    return recovered?.status === 'PUBLISHED' && processed(recovered.id)
  })
  assert.equal(count('monitoring', 'SELECT count(*) FROM alerts WHERE service_id=' + quote(service)), 1)
  evidence('injected projection rollback retained observations and produced one alert after retry')
}

async function outboxCompletion(first, payment) {
  // Install the test-only fault before asking the simulator to recover.
  const organization = quote(first.organization)
  inspect('monitoring', `ALTER TABLE alert_outbox ADD CONSTRAINT op123_fail_completion
    CHECK (organization_id <> ${organization} OR event_type <> 'ALERT_RESOLVED'
      OR publication_status <> 'PUBLISHED') NOT VALID`)
  await scenario('payment', 'HEALTHY')
  let event
  try {
    // Hold the simulated target down until the completion fault is installed.
    await env.until('Kafka accepted resolution while database rejected completion', () => {
      event = outbox(payment, 'ALERT_RESOLVED')
      return event?.status === 'PENDING' && inbox(event.id)?.status === 'PROCESSED'
    })
    assert(event.leased)
  } finally { inspect('monitoring', 'ALTER TABLE alert_outbox DROP CONSTRAINT op123_fail_completion') }
  await env.until('original resolution published after failed completion', () =>
    outbox(payment, 'ALERT_RESOLVED')?.status === 'PUBLISHED', 40000)
  assert.equal(outbox(payment, 'ALERT_RESOLVED').id, event.id)
  assert.equal(count('incident', 'SELECT count(*) FROM alert_event_inbox WHERE event_id=' + quote(event.id)), 1)
  assert.equal(count('incident', "SELECT count(*) FROM incident_timeline WHERE event_type='ALERT_RESOLUTION_RECORDED' AND message LIKE '%" + event.id + "%'"), 1)
  evidence('injected outbox completion failure, same event ID on replay, one resolution evidence')
}

async function quarantine(first, second, payment, order) {
  const event = fixture(first, payment, 'opened', undefined, 'MEDIUM')
  const resolution = fixture(first, payment, 'resolved', event.aggregateId, 'MEDIUM')
  const independent = fixture(second, order, 'opened')
  inspect('incident', "ALTER TABLE incident_timeline ADD CONSTRAINT op123_fail_link CHECK (event_type <> 'ALERT_LINKED' OR message NOT LIKE '%"
    + event.aggregateId + "%') NOT VALID")
  try {
    send(event, resolution, independent)
    await env.until('opening quarantined and other tenant processed', () =>
      inbox(event.eventId)?.status === 'QUARANTINED' && processed(independent.eventId))
    assert.equal(linkCount(event.aggregateId, first.organization), 0)
    assert.equal(inbox(resolution.eventId).status, 'PENDING')
    await env.until('quarantine backlog snapshot refresh', () =>
      /incident\.inbox\.quarantine\.backlog=1(?:\.0)?(?: |$)/
        .test(snapshot(incident, 'incident.inbox.quarantine.backlog', 'incident.inbox.pending.age.seconds')), 15000, 1000)
  } finally { inspect('incident', 'ALTER TABLE incident_timeline DROP CONSTRAINT op123_fail_link') }
  const id = quote(event.eventId)
  const changed = inspect('incident', `SELECT requeue_quarantined_alert_event(${id},${quote(first.organization)},
    'QUARANTINED', (SELECT quarantined_at FROM alert_event_inbox WHERE event_id=${id}), 'OP-12.3 controlled fault removed')`)
  assert.equal(changed, 't')
  await env.until('requeued opening and dependent resolution processed', () => processed(event.eventId) && processed(resolution.eventId))
  assert.equal(linkCount(event.aggregateId, first.organization), 1)
  assert.equal(count('incident', 'SELECT count(*) FROM alert_event_inbox_recovery_audit WHERE event_id=' + id), 2)
  assert.equal(count('incident', "SELECT count(*) FROM incident_timeline WHERE event_type='ALERT_LINKED' AND message LIKE '%" + event.eventId + "%'"), 1)
  evidence('quarantine rollback, dependency blocking, guarded requeue, two audit entries')
}

async function concurrency(first, second, payment, order, realEvent) {
  const old = linkIncident(realEvent.episode, first.organization)
  const opening = fixture(first, payment, 'opened', undefined, 'CRITICAL')
  const parallel = fixture(first, payment, 'opened', undefined, 'MEDIUM')
  const otherTenant = fixture(second, order, 'opened', opening.aggregateId, 'HIGH')
  const delivered = [opening, parallel, otherTenant]
  const original = JSON.parse(inspect('monitoring', `SELECT jsonb_build_object('eventId',event_id,'eventType',event_type,
    'schemaVersion',schema_version,'organizationId',organization_id,'aggregateType',aggregate_type,
    'aggregateId',aggregate_id,'occurredAt',to_char(occurred_at at time zone 'UTC','YYYY-MM-DD"T"HH24:MI:SS.US"Z"'),
    'payload',payload) FROM alert_outbox WHERE event_id=${quote(realEvent.id)}`))
  // Match the immutable wire JSON using the actual first receipt, including timestamp rendering.
  const replay = JSON.parse(inspect('incident', 'SELECT event_envelope FROM alert_event_inbox WHERE event_id=' + quote(realEvent.id)))
  assert.equal(original.eventId, replay.eventId)
  send(replay, replay, ...delivered, opening, otherTenant)
  await env.until('concurrent distinct and duplicate events applied', () => delivered.every(event => processed(event.eventId)))
  await env.until('duplicate source offsets committed', caughtUp, 25000, 500)
  for (const event of delivered) {
    assert.equal(count('incident', 'SELECT count(*) FROM alert_event_inbox WHERE event_id=' + quote(event.eventId)), 1)
    assert.equal(linkCount(event.aggregateId, event.organizationId), 1)
  }
  assert.equal(linkIncident(opening.aggregateId, first.organization), old)
  assert.equal(linkIncident(parallel.aggregateId, first.organization), old)
  assert.notEqual(linkIncident(otherTenant.aggregateId, second.organization), old)
  const details = await known(first, 'GET', '/incidents/' + old)
  assert.equal(details.severity, 'CRITICAL')
  const foreign = await request(second, 'GET', api + '/incidents/' + old)
  assert.equal(foreign.status, 404)
  assert.equal(count('incident', "SELECT count(*) FROM incident_timeline WHERE incident_id=" + quote(old)
    + " AND event_type='SEVERITY_CHANGED'"), 1)
  evidence('two worker instances each, canonical event replay, tenant separation and one severity escalation')
}

async function boundedLoad(workspaces, services) {
  const start = timestamp()
  const successes = [], failures = []
  await Promise.all(Array.from({ length: load.workers }, async (_, worker) => {
    for (let n = 0; n < load.rounds && !env.aborted; n++) {
      const tenant = (worker + n) % workspaces.length
      const route = n % 2 ? '/services/' + services[tenant] + '/health' : '/incidents'
      const before = timestamp()
      try {
        const response = await request(workspaces[tenant], 'GET', api + route)
        ;(response.status === 200 ? successes : failures).push({ ms: elapsed(before), status: response.status })
      } catch { failures.push({ ms: elapsed(before), status: 'transport' }) }
    }
  }))
  const ms = elapsed(start)
  const sorted = [...successes, ...failures].map(result => result.ms).sort((a,b) => a-b)
  const percentile = q => sorted[Math.max(0, Math.ceil(sorted.length * q) - 1)]
  const duplicates = count('monitoring', `SELECT count(*) FROM (SELECT organization_id,aggregate_id,event_type
    FROM alert_outbox GROUP BY 1,2,3 HAVING count(*)>1) duplicates`)
    + count('incident', 'SELECT count(*) FROM (SELECT organization_id,alert_id FROM incident_alerts GROUP BY 1,2 HAVING count(*)>1) duplicates')
    + count('incident', `SELECT count(*) FROM (SELECT organization_id,correlation_service_id FROM incidents
        WHERE source='ALERT_CORRELATION' AND status <> 'RESOLVED' GROUP BY 1,2 HAVING count(*)>1) duplicates`)
    + count('incident', `SELECT count(*) FROM (SELECT organization_id,incident_id,event_type,message FROM incident_timeline
        WHERE event_type IN ('ALERT_LINKED','ALERT_RESOLUTION_RECORDED','SEVERITY_CHANGED') GROUP BY 1,2,3,4
        HAVING count(*)>1) duplicates`)
  const pending = { outbox: count('monitoring', "SELECT count(*) FROM alert_outbox WHERE publication_status='PENDING'"),
    inbox: count('incident', "SELECT count(*) FROM alert_event_inbox WHERE processing_status='PENDING'") }
  assert.equal(failures.length, 0)
  assert.equal(duplicates, 0)
  evidence('bounded workload', { ...load, workspaces: workspaces.length, loadProbeServices: services.length,
    completed: sorted.length, success: successes.length, failed: failures.length, windowMs: ms,
    requestsPerSecond: +(1000 * sorted.length / ms).toFixed(2), medianMs: percentile(.5),
    p95Ms: percentile(.95), pending, duplicates })
}

try {
  console.log('RUN', env.id, 'private logs', env.dir)
  watchdog = setTimeout(stop, 9 * 60 * 1000)
  await setup()
  const first = await workspace('verification-a'), second = await workspace('verification-b')
  const payment = await register(first, 'payment'), order = await register(second, 'order')
  if (phase3Smoke) {
    await smoke(first, second, payment)
  } else if (postgresOnly) {
    const baseline = fixture(first, payment, 'opened')
    send(baseline)
    await env.until('committed baseline receipt', () => processed(baseline.eventId))
    await env.until('committed baseline offset', caughtUp, 25000, 500)
    await postgresFailure(first, second, order)
    await quarantine(first, second, payment, order)
  } else {
    const realEvent = await kafkaOutage(first, payment)
    const awaitHealth = await healthCrash(second, order)
    await redisFailure(first)
    await httpFailure(first)
    await awaitHealth()
    await postgresFailure(first, second, order)
    await start('monitoring-service', 'monitoring-replica')
    await start('incident-service', 'incident-replica')
    await outboxCompletion(first, payment)
    await projectionRollback(first)
    await quarantine(first, second, payment, order)
    await concurrency(first, second, payment, order, realEvent)
    await boundedLoad([first, second], [payment, order])
  }
} catch (failure) {
  console.error('FAIL', String(failure.message).split('\n')[0],
    failure.stack?.split('\n').find(line => line.includes('verify.mjs'))?.trim() ?? '')
  process.exitCode = 1
} finally {
  clearTimeout(watchdog)
  try { await env.close() }
  catch (failure) { console.error(failure.message); process.exitCode = 1 }
}
