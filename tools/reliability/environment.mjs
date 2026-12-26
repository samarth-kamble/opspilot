import assert from 'node:assert/strict'
import { execFileSync, spawn } from 'node:child_process'
import { randomBytes, randomUUID } from 'node:crypto'
import fs from 'node:fs'
import net from 'node:net'
import os from 'node:os'
import path from 'node:path'
import { setTimeout as wait } from 'node:timers/promises'

export const secret = () => randomBytes(32).toString('hex')
export const listenUrl = port => 'http://127.0.0.1:' + port

export class DisposableEnvironment {
  id = randomUUID()
  containers = new Set()
  processes = new Set()
  ports = new Set()
  base = { PATH: process.env.PATH, HOME: process.env.HOME, LANG: 'en_US.UTF-8',
    SPRING_PROFILES_ACTIVE: 'local-dev', SERVER_ADDRESS: '127.0.0.1' }
  java = process.env.JAVA_HOME ? path.join(process.env.JAVA_HOME, 'bin/java') : 'java'
  dir = fs.mkdtempSync(path.join(os.tmpdir(), 'opspilot-op123-'))
  topic = 'opspilot.verify.' + this.id
  group = this.topic + '.incident'
  aborted = false

  run(file, args, env = {}, input = '') {
    return execFileSync(file, args, {
      encoding: 'utf8', input, env: { ...this.base, ...env }, timeout: 25000,
      stdio: ['pipe', 'pipe', 'pipe'],
    }).trim()
  }

  async until(stage, check, timeout = 60000, interval = 350) {
    const end = performance.now() + timeout
    while (performance.now() < end && !this.aborted) {
      const value = await check()
      if (value) return value
      await wait(interval)
    }
    throw new Error((this.aborted ? 'Interrupted' : 'Timed out') + ' at ' + stage)
  }

  async port() {
    while (true) {
      const listener = net.createServer()
      await new Promise((resolve, reject) => {
        listener.once('error', reject)
        listener.listen(0, '127.0.0.1', resolve)
      })
      const port = listener.address().port
      await new Promise(resolve => listener.close(resolve))
      if (this.ports.has(port)) continue
      this.ports.add(port)
      return port
    }
  }

  container(image, args, env = {}) {
    const id = this.run('docker', ['run', '--rm', '--pull=never', '-d', '--label',
      'opspilot.reliability=' + this.id, ...args, ...Object.keys(env).flatMap(key => ['-e', key]), image], env)
    assert.match(id, /^[a-f0-9]{64}$/)
    this.containers.add(id)
    return id
  }

  owned(id) {
    assert(this.containers.has(id), 'Refusing to operate on an unregistered container')
    const label = this.run('docker', ['inspect', '-f', '{{index .Config.Labels "opspilot.reliability"}}', id])
    assert.equal(label, this.id, 'Refusing to operate on a container owned by another run')
    return id
  }

  async infra() {
    const endpoint = this.run('docker', ['context', 'inspect', '--format', '{{.Endpoints.docker.Host}}'])
    assert(endpoint.startsWith('unix://'), 'The disposable loopback harness requires a local Docker Unix socket')
    this.pg = this.container('pgvector/pgvector:pg17', ['-p', '127.0.0.1::5432'],
      { POSTGRES_USER: 'postgres', POSTGRES_PASSWORD: secret() })
    this.redis = this.container('redis:8-alpine', ['-p', '127.0.0.1::6379'])
    this.pgPort = this.run('docker', ['port', this.pg, '5432/tcp']).split(':').at(-1)
    this.redisPort = this.run('docker', ['port', this.redis, '6379/tcp']).split(':').at(-1)
    const port = await this.port()
    this.kafkaPort = port
    this.kafka = this.container('apache/kafka:4.1.1', ['-p', '127.0.0.1:' + port + ':9092'], {
      KAFKA_NODE_ID: '1', KAFKA_PROCESS_ROLES: 'broker,controller',
      KAFKA_LISTENERS: 'INTERNAL://:29092,EXTERNAL://:9092,CONTROLLER://:9093',
      KAFKA_ADVERTISED_LISTENERS: 'INTERNAL://localhost:29092,EXTERNAL://127.0.0.1:' + port,
      KAFKA_LISTENER_SECURITY_PROTOCOL_MAP: 'INTERNAL:PLAINTEXT,EXTERNAL:PLAINTEXT,CONTROLLER:PLAINTEXT',
      KAFKA_CONTROLLER_LISTENER_NAMES: 'CONTROLLER', KAFKA_INTER_BROKER_LISTENER_NAME: 'INTERNAL',
      KAFKA_CONTROLLER_QUORUM_VOTERS: '1@localhost:9093', KAFKA_OFFSETS_TOPIC_REPLICATION_FACTOR: '1',
      KAFKA_AUTO_CREATE_TOPICS_ENABLE: 'false', KAFKA_GROUP_INITIAL_REBALANCE_DELAY_MS: '0',
      KAFKA_HEAP_OPTS: '-Xms128m -Xmx384m',
    })
    await this.until('PostgreSQL readiness', () => {
      try {
        this.run('docker', ['exec', this.pg, 'pg_isready', '-h', '127.0.0.1', '-U', 'postgres'])
        return true
      } catch { return false }
    }, 30000)
    this.db = {}
    for (const service of ['identity', 'monitoring', 'incident']) {
      const prefix = service.toUpperCase() + '_DB_'
      const conf = { [prefix + 'USER']: 'opspilot_' + service + '_app', [prefix + 'PASSWORD']: secret(),
        [prefix + 'URL']: 'jdbc:postgresql://127.0.0.1:' + this.pgPort + '/opspilot_' + service }
      this.db[service] = conf
      const script = 'infrastructure/docker/postgres/provision-' + service + '.sh'
      const pg = this.owned(this.pg)
      if (service === 'identity') {
        const sql = fs.readFileSync(script, 'utf8').split("<<'SQL'\n")[1].split('\nSQL')[0]
        this.run('docker', ['exec', '-i', '-e', 'IDENTITY_DB_USER', '-e', 'IDENTITY_DB_PASSWORD',
          pg, 'psql', '-X', '-v', 'ON_ERROR_STOP=1', '-U', 'postgres', '-d', 'postgres'], conf, sql)
      } else this.run('sh', [script, '--container', pg], conf)
    }
    await this.until('Kafka readiness', () => {
      try {
        this.kafkaCommand('kafka-topics.sh', ['--list'])
        return true
      } catch { return false }
    }, 45000)
    this.run('docker', ['exec', '-i', '-e', 'KAFKA_ADMIN_BOOTSTRAP_SERVERS=localhost:29092',
      '-e', 'ALERT_LIFECYCLE_TOPIC=' + this.topic, this.owned(this.kafka), 'sh', '-s', '--', '--inside'], {},
      fs.readFileSync('infrastructure/docker/kafka/provision-alert-lifecycle.sh', 'utf8'))
    fs.writeFileSync(path.join(this.dir, 'hosts'), '127.0.0.1 localhost simulator.example.test\n::1 localhost\n', { mode: 0o600 })
    this.run('sh', ['infrastructure/scripts/generate-identity-keys.sh', this.dir])
  }

  kafkaCommand(command, args) {
    return this.run('docker', ['exec', this.owned(this.kafka), '/opt/kafka/bin/' + command,
      '--bootstrap-server', 'localhost:29092', ...args])
  }

  sql(service, query) {
    assert(['identity', 'monitoring', 'incident'].includes(service))
    return this.run('docker', ['exec', this.owned(this.pg), 'psql', '-X', '-v', 'ON_ERROR_STOP=1',
      '-U', 'postgres', '-d', 'opspilot_' + service, '-Atc', query])
  }

  pause(id) { this.run('docker', ['pause', this.owned(id)]) }
  unpause(id) { this.run('docker', ['unpause', this.owned(id)]) }

  async start(name, port, settings = {}, suffix = '') {
    assert(!this.aborted)
    assert(this.ports.has(port), 'Refusing to use an unallocated port')
    const filename = path.join(this.dir, name + suffix + '.log')
    const fd = fs.openSync(filename, 'a', 0o600)
    const root = name === 'service-simulator' ? 'tools' : 'services'
    let child
    try {
      child = spawn(this.java, ['-Xmx224m', '-XX:ActiveProcessorCount=2', '-Dopspilot.reliability.run-id=' + this.id, '-Djdk.net.hosts.file=' + path.join(this.dir, 'hosts'),
        '-jar', root + '/' + name + '/target/' + name + '-0.0.1-SNAPSHOT.jar'], {
        env: { ...this.base, ...settings, SERVER_PORT: String(port) }, stdio: ['ignore', fd, fd],
      })
    } finally { fs.closeSync(fd) }
    const stopped = new Promise(resolve => child.once('exit', resolve))
    child.once('error', error => { console.error('Service spawn failed', name, error.code) })
    const process = { child, stopped, filename }
    this.processes.add(process)
    await this.until(name + ' startup', async () => {
      if (child.exitCode !== null || child.signalCode || !child.pid) throw new Error(name + ' exited. See ' + filename)
      try {
        return (await fetch(listenUrl(port) + (name === 'service-simulator' ? '/health' : '/actuator/health'),
          { signal: AbortSignal.timeout(1000) })).ok
      } catch { return false }
    }, 45000)
    return process
  }

  async crash(process) {
    assert(this.processes.has(process), 'Refusing to terminate an unregistered process')
    assert(process.child.kill('SIGKILL'), 'Could not kill disposable worker')
    await this.until('worker exit', () => process.child.signalCode === 'SIGKILL', 5000, 50)
  }

  async close() {
    let failures = 0
    for (const { child } of [...this.processes].reverse()) {
      if (child.exitCode === null && child.signalCode === null) child.kill('SIGTERM')
    }
    const live = () => [...this.processes].filter(({ child }) => child.pid && child.exitCode === null && child.signalCode === null)
    for (let i = 0; i < 24 && live().length; i++) await wait(250)
    for (const { child } of live()) child.kill('SIGKILL')
    for (let i = 0; i < 20 && live().length; i++) await wait(100)
    failures += live().length
    for (const id of [...this.containers].reverse()) {
      let owned
      try { owned = this.owned(id) } catch {
        try {
          this.run('docker', ['inspect', id])
          failures++
        } catch {
          // Inspect returns nonzero for removed containers. Check daemon availability separately.
          try { this.run('docker', ['info', '--format', '{{.ServerVersion}}']) } catch { failures++ }
        }
        continue
      }
      try { this.run('docker', ['unpause', owned]) } catch { /* already running */ }
      try { this.run('docker', ['stop', '-t', '2', owned]) }
      catch { failures++; console.error('Cleanup could not stop owned container', id) }
    }
    for (const pem of ['public.pem', 'private.pem']) fs.rmSync(path.join(this.dir, pem), { force: true })
    if (failures) throw new Error('Cleanup incomplete. Inspect run ' + this.id)
    console.log('PASS cleanup, all owned processes and containers stopped and temporary signing keys removed')
  }
}
