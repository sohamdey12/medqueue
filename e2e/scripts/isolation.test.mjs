import { test } from 'node:test';
import assert from 'node:assert/strict';
import { validOrigin, projectName, assertFresh, assertConfig, assertPreserved } from './isolation.mjs';
const project = projectName('0123456789abcdef01234567');
const origin = 'http://127.0.0.1:49152';
function config() { return { name: project, services: {
  'verify-fixture':{image:'node:24.23.0-bookworm-slim',volumes:[{target:'/fixture.mjs',read_only:true}]},
  db: { volumes: [{ target: '/var/lib/postgresql', source: 'pgdata', type: 'volume' }] },
  backend: { environment: { MEDQUEUE_VERIFY_FIXTURE:'true', DB_URL: 'jdbc:postgresql://db:5432/medqueue', SPRING_PROFILES_ACTIVE: 'local-browser', MEDQUEUE_BROWSER_ORIGIN: origin } },
  web: { ports: [{ target: 80, published: '49152', host_ip: '127.0.0.1', protocol: 'tcp' }] },
}, volumes: { pgdata: { name: `${project}_pgdata` } }, networks: { default: { name: `${project}_default` } } }; }
test('only explicit nonstandard IPv4 loopback HTTP origins pass', () => {
  assert.equal(validOrigin(origin), true);
  for (const input of [undefined, 'http://localhost:49152', 'https://127.0.0.1:49152', 'http://127.0.0.1:8080',
    'http://127.0.0.1:65536', 'http://127.0.0.1:1023', 'http://127.0.0.1:49152/', 'http://127.0.0.1:49152@evil.example']) assert.equal(validOrigin(input), false);
});
test('project IDs must be constrained random identifiers', () => {
  assert.equal(project, 'medqueue-4d-0123456789abcdef01234567');
  for (const id of ['medqueue', '../prod', '0123456789abcdef0123456Z']) assert.throws(() => projectName(id));
});
test('existing project volumes, containers and networks are rejected before startup', () => {
  assert.doesNotThrow(() => assertFresh(project, ['medqueue_pgdata'], ['medqueue-db-1'], ['medqueue_default']));
  assert.throws(() => assertFresh(project, [`${project}_pgdata`], [], []));
  assert.throws(() => assertFresh(project, [], [`${project}-db-1`], []));
  assert.throws(() => assertFresh(project, [], [], [`${project}_default`]));
});
test('correct private topology accepted, insecure and external variants rejected', () => {
  assert.doesNotThrow(() => assertConfig(config(), project, origin));
  for (const modify of [c => c.services.web.ports[0].host_ip = '0.0.0.0', c => c.services.backend.ports = [{target:8080}],
    c => c.volumes.pgdata.external = true, c => c.volumes.pgdata.name = 'medqueue_pgdata', c => c.networks.default.external = true,
    c => c.services.backend.environment.DB_URL = 'jdbc:postgresql://production/medqueue', c => c.services.backend.environment.MEDQUEUE_BROWSER_ORIGIN = 'http://localhost:49152',
    c => c.services.db.volumes[0].type = 'bind', c => c.services.db.container_name = 'medqueue-db-1']) {
    const candidate = config(); modify(candidate); assert.throws(() => assertConfig(candidate, project, origin));
  }
});
test('preservation assertions reject disappearance of any previous resource', () => {
  assert.doesNotThrow(() => assertPreserved(['a','b'], ['a','b','c']));
  assert.throws(() => assertPreserved(['a','b'], ['b','c']));
});
