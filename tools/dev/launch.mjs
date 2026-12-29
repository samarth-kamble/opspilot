import { spawn } from 'node:child_process';
import { createHash, createPrivateKey, createPublicKey } from 'node:crypto';
import { access, mkdir, readFile, readdir, stat, writeFile } from 'node:fs/promises';
import net from 'node:net';
import path from 'node:path';
import { setTimeout as sleep } from 'node:timers/promises';
import { parseEnv } from 'node:util';

const root = path.resolve(import.meta.dirname, '../..');
const services = [
  ['Identity', 8081, 'identity-service'],
  ['Monitoring', 8082, 'monitoring-service'],
  ['Incident', 8083, 'incident-service'],
  ['Gateway', 8080, 'api-gateway'],
  ['Simulator', 8090, 'service-simulator'],
];
const children = new Set();
const abort = new AbortController();
let stopping = false;

function report(message) {
  console.log('[dev] ' + message);
}

function terminate(child, signal) {
  if (!child.pid || child.closed) return;
  try { process.kill(-child.pid, signal); }
  catch (error) { if (error.code !== 'ESRCH') throw error; }
}

function stop(signal) {
  if (stopping) return;
  stopping = true;
  abort.abort();
  if (signal) process.exitCode = signal === 'SIGINT' ? 130 : 143;
  for (const child of children) terminate(child, 'SIGTERM');
  const timer = setTimeout(() => {
    for (const child of children) terminate(child, 'SIGKILL');
  }, 6000);
  timer.unref();
}

for (const signal of ['SIGINT', 'SIGTERM']) process.on(signal, () => stop(signal));

function launch(name, file, args, env, { quiet = false, timeout = 0, input } = {}) {
  abort.signal.throwIfAborted();
  // Give each command its own process group, including Next.js and Maven children.
  const child = spawn(file, args, { cwd: root, env, detached: true, stdio: ['pipe', 'pipe', 'pipe'] });
  children.add(child);
  let output = '';
  let expired = false;
  const timer = timeout && setTimeout(() => {
    expired = true;
    terminate(child, 'SIGKILL');
  }, timeout);
  function lines(stream, label) {
    let partial = '';
    stream.setEncoding('utf8');
    stream.on('data', chunk => {
      if (quiet) {
        if (label === 'stdout') output = (output + chunk).slice(-16384);
        return;
      }
      const complete = (partial + chunk).split(/\r?\n/);
      partial = complete.pop();
      for (const line of complete) if (line) console.log('[' + name + '] ' + line);
    });
    stream.on('end', () => {
      if (!quiet && partial) console.log('[' + name + '] ' + partial);
    });
  }
  lines(child.stdout, 'stdout');
  lines(child.stderr, 'stderr');
  child.stdin.on('error', () => {});
  child.stdin.end(input);
  let startError;
  child.on('error', error => { startError = error.code || 'spawn failure'; });
  const done = new Promise(resolve => child.once('close', (code, signal) => {
    if (timer) clearTimeout(timer);
    child.closed = true;
    children.delete(child);
    resolve({ code, signal, output: output.trim(), expired, startError });
  }));
  return { child, done };
}

async function run(name, file, args, env, options = {}) {
  const result = await launch(name, file, args, env, options).done;
  abort.signal.throwIfAborted();
  if (result.code !== 0) {
    throw new Error(name + ' failed (' + (result.startError || (result.expired ? 'timeout' : result.signal || result.code)) + ').');
  }
  return result.output;
}

async function checkPort(port) {
  for (const host of ['127.0.0.1', '::1']) {
    const listener = net.createServer();
    try {
      await new Promise((resolve, reject) => {
        listener.once('error', reject);
        listener.listen({ port, host, exclusive: true }, resolve);
      });
    } catch (error) {
      if (host === '::1' && ['EAFNOSUPPORT', 'EADDRNOTAVAIL', 'EPROTONOSUPPORT'].includes(error.code)) continue;
      if (error.code === 'EADDRINUSE') {
        throw new Error('Port ' + port + ' is already in use. Stop its owner before starting this launcher.');
      }
      throw error;
    }
    await new Promise((resolve, reject) => listener.close(error => error ? reject(error) : resolve()));
  }
}

async function waitUntil(name, check, seconds, child) {
  const deadline = performance.now() + seconds * 1000;
  while (performance.now() < deadline) {
    abort.signal.throwIfAborted();
    if (child?.closed || child?.exitCode != null || child?.signalCode) {
      throw new Error(name + ' exited before becoming ready. See its log above.');
    }
    if (await check()) return;
    await sleep(400, undefined, { signal: abort.signal });
  }
  throw new Error(name + ' did not become ready within ' + seconds + ' seconds.');
}

async function ready(url, json) {
  try {
    const response = await fetch(url, { signal: AbortSignal.timeout(1200), redirect: 'error' });
    if (!json || !response.ok) {
      await response.body?.cancel();
      return response.ok;
    }
    return (await response.json()).status === 'UP';
  } catch { return false; }
}

const envNames = /^(?:POSTGRES_|REDIS_|IDENTITY_|MONITORING_|INCIDENT_|GATEWAY_|KAFKA_|ALERT_LIFECYCLE_|OPSPILOT_MAILPIT_|OPERATIONS_SAMPLE_MS$|HTTP_RESILIENCE_)/;
const loopbacks = ['localhost', '127.0.0.1'];
const databases = ['identity', 'monitoring', 'incident'];

async function environment() {
  let file;
  try { file = parseEnv(await readFile(path.join(root, '.env'), 'utf8')); }
  catch (error) {
    if (error.code === 'ENOENT') throw new Error('Create the root .env from .env.example and fill in local credentials first.');
    throw error;
  }
  const env = {
    ...Object.fromEntries(Object.entries(file).filter(([name]) => envNames.test(name))),
    ...process.env,
    SPRING_PROFILES_ACTIVE: 'local-dev',
    COMPOSE_FILE: path.join(root, 'compose.yaml'),
    COMPOSE_PROJECT_NAME: 'opspilot',
    COMPOSE_DISABLE_ENV_FILE: '1',
    OPSPILOT_PRESERVE_DB_PASSWORDS: 'true',
    MONITORING_SCHEDULER_ENABLED: 'true',
    MONITORING_ALERT_PROCESSOR_ENABLED: 'true',
    MONITORING_KAFKA_PRODUCER_ENABLED: 'true',
    INCIDENT_KAFKA_CONSUMER_ENABLED: 'true',
    INCIDENT_INBOX_PROCESSOR_ENABLED: 'true',
  };
  delete env.COMPOSE_ENV_FILES;
  const tokenNames = ['IDENTITY_GATEWAY_SERVICE_TOKEN', 'IDENTITY_MONITORING_SERVICE_TOKEN', 'IDENTITY_INCIDENT_SERVICE_TOKEN'];
  const needed = ['POSTGRES_PASSWORD', ...tokenNames];
  for (const service of databases) {
    const prefix = service.toUpperCase();
    needed.push(prefix + '_DB_USER', prefix + '_DB_PASSWORD');
    const urlKey = prefix + '_DB_URL';
    env[urlKey] ||= 'jdbc:postgresql://localhost:5432/opspilot_' + service;
    if (!loopbacks.some(host => env[urlKey] === 'jdbc:postgresql://' + host + ':5432/opspilot_' + service)) {
      throw new Error(urlKey + ' must point to its local Compose database.');
    }
  }
  const missing = needed.filter(name => !env[name]?.trim());
  if (missing.length) throw new Error('Configure these settings in .env or export them first: ' + missing.join(', '));
  const tokens = tokenNames.map(name => env[name]);
  if (new Set(tokens).size !== tokens.length || tokens.some(token => token.length < 32 || token.length > 256)) {
    throw new Error('Use three distinct internal service tokens of 32–256 characters.');
  }
  const roles = databases.map(service => env[service.toUpperCase() + '_DB_USER']);
  if (new Set(roles).size !== roles.length || roles.includes(env.POSTGRES_USER || 'opspilot')
      || roles.some(role => !/^[a-z_][a-z0-9_]{0,62}$/.test(role))) {
    throw new Error('Configure three distinct, dedicated local PostgreSQL roles.');
  }
  for (const [key, port, suffix] of [
    ['GATEWAY_IDENTITY_URL', 8081, ''], ['GATEWAY_MONITORING_URL', 8082, ''],
    ['GATEWAY_INCIDENT_URL', 8083, ''], ['GATEWAY_JWKS_URL', 8081, '/.well-known/jwks.json'],
    ['MONITORING_IDENTITY_URL', 8081, ''], ['INCIDENT_IDENTITY_URL', 8081, ''], ['INCIDENT_MONITORING_URL', 8082, ''],
  ]) {
    if (env[key] && !loopbacks.some(host => env[key] === 'http://' + host + ':' + port + suffix)) {
      throw new Error(key + ' must point to the expected loopback service.');
    }
  }
  if (!loopbacks.includes(env.REDIS_HOST || 'localhost') || (env.REDIS_PORT || '6379') !== '6379'
      || !loopbacks.some(host => (env.KAFKA_BOOTSTRAP_SERVERS || 'localhost:9092') === host + ':9092')
      || (env.MONITORING_METADATA_CACHE_ENABLED === 'true'
        && (!loopbacks.includes(env.MONITORING_CACHE_REDIS_HOST || 'localhost')
          || (env.MONITORING_CACHE_REDIS_PORT || '6379') !== '6379'))) {
    throw new Error('The launcher requires local Compose Redis and Kafka endpoints.');
  }
  const allowlist = env.MONITORING_CHECK_DEVELOPMENT_ALLOWLIST?.split(',').filter(Boolean) || [];
  env.MONITORING_CHECK_DEVELOPMENT_ALLOWLIST = [...new Set([...allowlist, 'simulator.example.test:8090'])].join(',');
  await signingKeys(env);
  return env;
}

async function signingKeys(env) {
  try {
    const pem = async (kind) => {
      const key = 'IDENTITY_JWT_' + kind.toUpperCase() + '_KEY';
      env[key] ||= 'file:./credentials/identity/' + kind + '.pem';
      if (!env[key].startsWith('file:')) throw new Error('Expected a PEM file reference.');
      return readFile(path.resolve(root, env[key].slice(5)));
    };
    const privateKey = createPrivateKey(await pem('private'));
    const publicKey = createPublicKey(await pem('public'));
    const options = { type: 'spki', format: 'der' };
    if (privateKey.asymmetricKeyType !== 'rsa' || privateKey.asymmetricKeyDetails.modulusLength < 2048
        || !createPublicKey(privateKey).export(options).equals(publicKey.export(options))) throw new Error('Invalid key pair.');
  } catch {
    throw new Error('Configure readable, matching RSA signing PEMs. To create a missing pair, run sh infrastructure/scripts/generate-identity-keys.sh.');
  }
}

const compose = ['compose', '--project-directory', root, '-f', 'compose.yaml', '-p', 'opspilot'];
async function provision(env) {
  function sql(command) {
    return run('PostgreSQL inspection', 'docker', [...compose, 'exec', '-T', 'postgres', 'sh', '-c',
      'exec psql -X -v ON_ERROR_STOP=1 -U "$POSTGRES_USER" -d postgres -At'], env,
    { input: command + '\n', quiet: true, timeout: 15000 });
  }
  for (const service of databases) {
    const prefix = service.toUpperCase();
    const role = env[prefix + '_DB_USER'];
    const database = 'opspilot_' + service;
    const owner = await sql("SELECT pg_get_userbyid(datdba) FROM pg_database WHERE datname='" + database + "'");
    if (owner && owner !== role) throw new Error(database + ' has a different owner. Refusing to change it.');
    const roleExists = await sql("SELECT 1 FROM pg_roles WHERE rolname='" + role + "'");
    async function checkCredentials(target) {
      try {
        await run('PostgreSQL credential check', 'docker', [...compose, 'exec', '-T', '-e', 'PGPASSWORD',
          '-e', 'PGCONNECT_TIMEOUT=3', 'postgres', 'psql', '-X', '-h', '127.0.0.1', '-U', role,
          '-d', target, '-Atc', 'SELECT 1'], { ...env, PGPASSWORD: env[prefix + '_DB_PASSWORD'] },
        { quiet: true, timeout: 10000 });
      } catch (error) {
        abort.signal.throwIfAborted();
        throw new Error(prefix + '_DB credentials could not connect. Existing credentials were left intact.', { cause: error });
      }
    }
    if (!owner) {
      if (roleExists) await checkCredentials('postgres');
      report('Provisioning ' + database);
      await run('Provision ' + database, 'sh', ['infrastructure/docker/postgres/provision-' + service + '.sh'],
        env, { quiet: true, timeout: 30000 });
    }
    await checkCredentials(database);
    report(database + ' ready');
  }
  await run('Kafka topics', 'sh', ['infrastructure/docker/kafka/provision-alert-lifecycle.sh'], env, { timeout: 60000 });
}

async function fingerprint(inputs, javaVersion) {
  const hash = createHash('sha256').update(javaVersion);
  async function add(relative) {
    const file = path.join(root, relative);
    const info = await stat(file);
    if (info.isDirectory()) {
      for (const entry of (await readdir(file)).sort()) await add(path.join(relative, entry));
    } else {
      const bytes = await readFile(file);
      hash.update(relative + '\0' + bytes.length + '\0').update(bytes);
    }
  }
  for (const input of inputs) await add(input);
  return hash.digest('hex');
}

function jar(module) {
  const dir = module === 'service-simulator' ? 'tools' : 'services';
  return dir + '/' + module + '/target/' + module + '-0.0.1-SNAPSHOT.jar';
}

async function build(name, modules, inputs, options, env, javaVersion) {
  const stamp = path.join(root, path.dirname(jar(modules[0])), '.dev-' + name + '.json');
  const signature = await fingerprint(['pom.xml', 'mvnw', '.mvn', ...inputs], javaVersion);
  async function artifacts() {
    return Promise.all(modules.map(async module => {
      const info = await stat(path.join(root, jar(module)));
      return [module, info.size, info.ctimeMs];
    }));
  }
  try {
    const previous = JSON.parse(await readFile(stamp, 'utf8'));
    if (previous.signature === signature && JSON.stringify(previous.artifacts) === JSON.stringify(await artifacts())) {
      report('Using current ' + name + ' JARs');
      return;
    }
  } catch (error) {
    if (error.code !== 'ENOENT' && !(error instanceof SyntaxError)) throw error;
  }
  await run('Build ' + name, './mvnw', ['-B', '-ntp', ...options, '-Dmaven.test.skip=true', 'clean', 'package'],
    env, { timeout: 300000 });
  await mkdir(path.dirname(stamp), { recursive: true });
  await writeFile(stamp, JSON.stringify({ signature, artifacts: await artifacts() }) + '\n');
}

async function backend() {
  for (const [, port] of services) await checkPort(port);
  const env = await environment();
  const java = env.JAVA_HOME ? path.join(env.JAVA_HOME, 'bin/java') : 'java';
  const javaVersion = await run('Java version', java, ['--version'], env, { quiet: true, timeout: 6000 });
  if (!/^.*\b27(?:[.\s]|$)/m.test(javaVersion.split('\n')[0])) throw new Error('Java 27 is required.');
  await run('Docker Compose', 'docker', [...compose, 'up', '-d', '--no-recreate', '--wait', '--wait-timeout', '150',
    'postgres', 'redis', 'kafka', 'mailpit'], env, { timeout: 190000 });
  const mailpitPort = Number(env.OPSPILOT_MAILPIT_HTTP_PORT || 8025);
  await waitUntil('Mailpit', () => ready('http://127.0.0.1:' + mailpitPort + '/readyz', false), 30);
  report('PostgreSQL, Redis, Kafka and Mailpit ready');
  await provision(env);
  const modules = services.slice(0, -1).map(([, , module]) => module);
  const paths = modules.map(module => 'services/' + module);
  await build('backend', modules, [...paths, 'libs/http-resilience'].flatMap(dir => [dir + '/pom.xml', dir + '/src/main']),
    ['-pl', paths.join(','), '-am'], env, javaVersion);
  await build('simulator', ['service-simulator'], ['tools/service-simulator/pom.xml', 'tools/service-simulator/src/main'],
    ['-f', 'tools/service-simulator/pom.xml'], env, javaVersion);

  // Catch listeners that claimed a port during infrastructure setup or packaging.
  for (const [, port] of services) await checkPort(port);
  for (const [name, port, module] of services) {
    const service = launch(name, java, ['-Xmx256m', '-XX:ActiveProcessorCount=2', '-jar', jar(module),
      '--server.address=127.0.0.1', '--server.port=' + port], env);
    service.done.then(result => {
      if (stopping) return;
      console.error('[dev] ' + name + ' stopped (' + (result.startError || result.signal || result.code) + ').');
      process.exitCode = 1;
      stop();
    });
    const endpoint = module === 'service-simulator' ? '/health' : '/actuator/health/readiness';
    await waitUntil(name, () => ready('http://127.0.0.1:' + port + endpoint, true), 75, service.child);
    report(name + ' ready at http://localhost:' + port);
  }
  report('Backend ready. Ctrl+C stops these JVMs and leaves Compose running.');
}

async function web() {
  await checkPort(3000);
  await access(path.join(root, 'apps/web/node_modules/next/package.json')).catch(() => {
    throw new Error('Install workspace dependencies first with pnpm install --frozen-lockfile.');
  });
  const app = launch('Web', 'pnpm', ['--dir', 'apps/web', 'dev', '--hostname', '127.0.0.1', '--port', '3000'],
    { ...process.env, NEXT_PUBLIC_API_URL: 'http://localhost:8080' });
  app.done.then(result => {
    if (stopping) return;
    if (result.code !== 0) process.exitCode = 1;
    stop();
  });
  await waitUntil('Next.js', () => ready('http://127.0.0.1:3000/login', false), 75, app.child);
  report('Web ready at http://localhost:3000. Gateway is http://localhost:8080.');
}

try {
  const mode = process.argv[2];
  if (process.argv.length !== 3 || !['backend', 'web'].includes(mode)) throw new Error('Use pnpm dev:backend or pnpm dev:web.');
  await (mode === 'backend' ? backend() : web());
} catch (error) {
  if (!stopping) {
    console.error('[dev] ' + error.message);
    process.exitCode = 1;
    stop();
  }
}
