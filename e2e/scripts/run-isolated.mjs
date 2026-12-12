import { randomBytes } from 'node:crypto';
import { spawnSync } from 'node:child_process';
import { mkdtempSync, writeFileSync, readFileSync } from 'node:fs';
import { createServer } from 'node:net';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { fileURLToPath } from 'node:url';
import { validOrigin, projectName, assertFresh, assertConfig, assertPreserved } from './isolation.mjs';

const root = fileURLToPath(new URL('../../', import.meta.url));
const e2e = join(root, 'e2e');
const ci = process.argv.includes('--ci');
if (process.argv.slice(2).some(a => a !== '--ci')) throw new Error('Unexpected runner argument.');
if (ci && (process.env.GITHUB_ACTIONS !== 'true' || process.env.RUNNER_ENVIRONMENT !== 'github-hosted'))
  throw new Error('CI bootstrap can run only on a GitHub-hosted runner.');
if (process.versions.node.split('.')[0] !== '24') throw new Error('Node.js 24.x is required.');
const password = ci ? `Mq!${randomBytes(24).toString('hex')}` : process.env.MQ_E2E_ADMIN_PASSWORD;
if (!password || password.length < 12 || password.length > 128 || /[\r\n]/.test(password))
  throw new Error('Provide a private synthetic administrator password of 12–128 characters.');
if (!ci && !process.stdin.isTTY) throw new Error('Use an interactive console for local bootstrap.');
const env = { ...process.env };
for (const key of Object.keys(env)) {
  if (/^(COMPOSE_|MQ_E2E_|PLAYWRIGHT_|PWDEBUG$|DEBUG$)/i.test(key)) delete env[key];
}
// No credentials are persisted in a dotenv file or emitted by config inspection.
Object.assign(env, {
  POSTGRES_PASSWORD: randomBytes(24).toString('hex'),
  APP_DB_PASSWORD: randomBytes(24).toString('hex'),
  MIGRATION_DB_PASSWORD: randomBytes(24).toString('hex'),
});
function call(command, args, { capture = false, childEnv = env, cwd = root, timeout = 1_800_000, label = command } = {}) {
  const result = spawnSync(command, args, {
    cwd, env: childEnv, encoding: 'utf8', timeout, windowsHide: true,
    stdio: capture ? ['ignore', 'pipe', 'pipe'] : 'inherit', maxBuffer: 8 * 1024 * 1024,
  });
  if (result.error || result.status !== 0) throw new Error(`${label} failed (exit ${result.status ?? 'unavailable'}).`);
  return capture ? result.stdout.trim() : undefined;
}
const docker = (args, capture = false) => call('docker', args, { capture, label: `Docker ${args[0]}` });
const lines = text => text ? text.split(/\r?\n/).filter(Boolean) : [];
function inventory() {
  return {
    volumes: lines(docker(['volume', 'ls', '--format', '{{.Name}}'], true)),
    containers: lines(docker(['ps', '-a', '--no-trunc', '--format', '{{.ID}}'], true)),
    names: lines(docker(['ps', '-a', '--format', '{{.Names}}'], true)),
    networks: lines(docker(['network', 'ls', '--format', '{{.Name}}'], true)),
  };
}
async function selectOrigin() {
  for (let attempt = 0; attempt < 5; attempt++) {
    const server = createServer();
    const port = await new Promise((resolvePort, reject) => {
      server.once('error', reject);
      server.listen(0, '127.0.0.1', () => resolvePort(server.address().port));
    });
    await new Promise((done, reject) => server.close(error => error ? reject(error) : done()));
    const origin = `http://127.0.0.1:${port}`;
    if (validOrigin(origin)) return origin;
  }
  throw new Error('Could not reserve a nonstandard loopback port.');
}
// The loopback origin must belong to this machine, never a remote Docker daemon.
const localSocket = value => typeof value === 'string' && /^(?:unix:\/\/\/|npipe:\/\/\/\/\.\/pipe\/)/i.test(value);
if (env.DOCKER_HOST && !localSocket(env.DOCKER_HOST)) throw new Error('Remote Docker host is not allowed.');
const contexts = JSON.parse(docker(['context', 'inspect'], true));
if (contexts.length !== 1 || !localSocket(contexts[0]?.Endpoints?.docker?.Host)) throw new Error('Local Docker context is required.');
const prior = inventory();
const project = projectName(randomBytes(12).toString('hex'));
const origin = await selectOrigin();
assertFresh(project, prior.volumes, prior.names, prior.networks);
const work = mkdtempSync(join(tmpdir(), 'medqueue-4d-runtime-'));
const override = join(work, 'compose.override.yaml');
const emptyEnv = join(work, 'empty.env');
writeFileSync(emptyEnv, '# Explicitly ignore the repository dotenv file.\n', { flag: 'wx' });
writeFileSync(join(work,'prior-inventory.json'),JSON.stringify(prior),{flag:'wx'});
writeFileSync(override, `services:\n  verify-fixture:\n    image: node:24.23.0-bookworm-slim\n    command: [node, /fixture.mjs]\n    volumes:\n      - ./e2e/scripts/verify-fixture.mjs:/fixture.mjs:ro\n  backend:\n    environment:\n      MEDQUEUE_VERIFY_FIXTURE: "true"\n      MEDQUEUE_BROWSER_ORIGIN: ${origin}\n  web:\n    ports: !override\n      - "127.0.0.1:${new URL(origin).port}:80"\n`, { flag: 'wx' });
const args = ['compose', '--project-name', project, '--project-directory', root, '--env-file', emptyEnv,
  '--file', join(root, 'compose.yaml'), '--file', override];
const compose = (command, capture = false) => docker([...args, ...command], capture);
const sql = statement => compose(['exec', '-T', 'db', 'psql', '-X', '-v', 'ON_ERROR_STOP=1', '-U', 'postgres', '-d', 'medqueue', '-Atc', statement], true);
console.log(`Isolated project: ${project}\nIsolated origin: ${origin}\nRuntime configuration (no secrets): ${work}`);
try {
  // Compose 2.24.4+ supports !override. Fail closed if unsupported or if the config differs.
  assertConfig(JSON.parse(compose(['config', '--format', 'json'], true)), project, origin);
  compose(['up', '--build', '--wait', '--wait-timeout', '300']);
  const actualPort = compose(['port', 'web', '80'], true);
  if (actualPort !== origin.replace('http://', '')) throw new Error('Unexpected published web port.');
  for (const service of ['db', 'backend', 'web']) {
    const id = compose(['ps', '-q', '--status', 'running', service], true);
    if (!/^[0-9a-f]{12,64}$/.test(id)) throw new Error('Expected exactly one running service container.');
    const labels = JSON.parse(docker(['inspect', '--format', '{{json .Config.Labels}}', id], true));
    if (labels['com.docker.compose.project'] !== project || labels['com.docker.compose.service'] !== service)
      throw new Error('Unexpected container identity.');
    if (service !== 'web') {
      const ports = JSON.parse(docker(['inspect', '--format', '{{json .NetworkSettings.Ports}}', id], true));
      if (Object.values(ports ?? {}).some(bindings => bindings?.length)) throw new Error('Private service exposed a port.');
    }
    if (service === 'db') {
      const mounts = JSON.parse(docker(['inspect', '--format', '{{json .Mounts}}', id], true));
      const data = mounts.filter(m => m.Destination === '/var/lib/postgresql');
      if (data.length !== 1 || data[0].Type !== 'volume' || data[0].Name !== `${project}_pgdata`)
        throw new Error('Unexpected database volume.');
    }
  }
  const readiness = await fetch(`${origin}/status`, { redirect: 'error', signal: AbortSignal.timeout(15000) });
  if (!readiness.ok || (await readiness.json()).status !== 'UP') throw new Error('Packaged application is not ready.');
  if (sql("SELECT string_agg(version,',' ORDER BY installed_rank) FROM medqueue.flyway_schema_history WHERE success AND version IS NOT NULL;") !== '1,2,3,4,5,6,7,8,9,10,11,12')
    throw new Error('Unexpected Flyway migration history.');
  if (sql('SELECT (SELECT count(*) FROM medqueue.account), (SELECT count(*) FROM medqueue.hospital), (SELECT count(*) FROM medqueue.audit_event);') !== '0|0|0')
    throw new Error('Isolated database is not empty before bootstrap.');
  console.log('PASS: exact local topology, new empty database, V1-V12 and readiness.');
  const bootstrap = ['run', '--no-deps', '-e', 'MEDQUEUE_BOOTSTRAP_EMAIL=admin@medqueue.example', '-e', 'SPRING_PROFILES_ACTIVE=bootstrap-admin', 'backend'];
  if (ci) call('python3', [join(e2e, 'scripts', 'bootstrap-ci.py'), 'docker', ...args, ...bootstrap], {
    childEnv: { ...env, MQ_E2E_ADMIN_PASSWORD: password }, timeout: 240_000, label: 'CI bootstrap',
  });
  else {
    console.log('Enter the same private synthetic password at the existing bootstrap prompt. Do not paste it into chat.');
    compose(bootstrap);
  }
  if (sql("SELECT (SELECT count(*) FROM medqueue.account WHERE kind='SUPER_ADMIN' AND active AND email='admin@medqueue.example'), (SELECT count(*) FROM medqueue.audit_event WHERE action='BOOTSTRAP_ADMIN');") !== '1|1')
    throw new Error('Unexpected bootstrap result.');
  const reportPath = join(work, 'browser-results.json');
  const browserEnv = { ...env, MQ_E2E_ADMIN_PASSWORD: password, MQ_E2E_ORIGIN: origin, MQ_E2E_ISOLATED: project, MQ_E2E_REPORT_PATH: reportPath };
  for (const key of ['POSTGRES_PASSWORD', 'APP_DB_PASSWORD', 'MIGRATION_DB_PASSWORD', 'GITHUB_TOKEN', 'NODE_AUTH_TOKEN']) delete browserEnv[key];
  console.log(`Sanitized browser report: ${reportPath}`);
  for (const key of Object.keys(browserEnv)) if (/^(DEBUG|PWDEBUG|PLAYWRIGHT_HTML_|PLAYWRIGHT_JSON_|PLAYWRIGHT_JUNIT_)/i.test(key)) delete browserEnv[key];
  // Use the installed lockfile binary rather than npx network fallback. Retain only status/title evidence.
  call(process.execPath, [join(e2e, 'node_modules', '@playwright', 'test', 'cli.js'), 'test'], {
    childEnv: browserEnv, cwd: e2e, timeout: 1_200_000, label: 'Chromium browser suite',
  });
  const report = JSON.parse(readFileSync(reportPath, 'utf8'));
  if (report.status !== 'passed' || report.discovered !== 14 || report.passed !== 14 || report.cases.length !== 14 || report.cases.some(c => c.status !== 'passed'))
    throw new Error('Unexpected browser test inventory or result.');
  console.log('PASS: 14/14 packaged browser regression cases.');
} finally {
  const after = inventory();
  writeFileSync(join(work,'after-inventory.json'),JSON.stringify(after),{flag:'wx'});
  assertPreserved(prior.volumes, after.volumes);
  assertPreserved(prior.containers, after.containers);
  assertPreserved(prior.networks, after.networks);
  console.log('PASS: pre-existing Docker volume/container/network inventory preserved.');
  console.log(`Retain the isolated project ${project} and its evidence. No shutdown, deletion or cleanup performed.`);
}
