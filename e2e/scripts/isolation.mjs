export const reservedPorts = new Set([5173, 8080, 18080]);
export function validOrigin(origin) {
  if (typeof origin !== 'string' || !/^http:\/\/127\.0\.0\.1:[1-9][0-9]{3,4}$/.test(origin)) return false;
  const port = Number(origin.split(':').at(-1));
  return port >= 1024 && port <= 65535 && !reservedPorts.has(port);
}
export function projectName(id) {
  if (!/^[0-9a-f]{24}$/.test(id)) throw new Error('Invalid isolated project ID.');
  return `medqueue-4d-${id}`;
}
export function assertFresh(project, volumes, containers, networks) {
  if (volumes.includes(`${project}_pgdata`) || networks.includes(`${project}_default`) ||
      containers.some(name => name.startsWith(`${project}-`) || name.startsWith(`${project}_`))) {
    throw new Error('Isolated project name is already in use. Preserve all resources and stop.');
  }
}
export function assertConfig(config, project, origin) {
  if (!validOrigin(origin) || config.name !== project) throw new Error('Unexpected project or origin.');
  const { db, backend, web, 'verify-fixture': fixture } = config.services ?? {};
  const expected = Number(origin.split(':').at(-1));
  const port = web?.ports?.[0];
  const data = db?.volumes?.filter(v => v.target === '/var/lib/postgresql');
  if (!db || !backend || !web || Object.keys(config.services).length !== 4 ||
      !fixture || fixture.image !== 'node:24.23.0-bookworm-slim' || fixture.ports?.length ||
      fixture.privileged || fixture.network_mode || fixture.volumes?.length !== 1 ||
      fixture.volumes[0].target !== '/fixture.mjs' || !fixture.volumes[0].read_only ||
      backend.environment?.MEDQUEUE_VERIFY_FIXTURE !== 'true' ||
      db.ports?.length || backend.ports?.length || web.ports?.length !== 1 ||
      Number(port?.target) !== 80 || Number(port?.published) !== expected || port?.host_ip !== '127.0.0.1' ||
      (port?.protocol ?? 'tcp') !== 'tcp' || backend.environment?.DB_URL !== 'jdbc:postgresql://db:5432/medqueue' ||
      backend.environment?.SPRING_PROFILES_ACTIVE !== 'local-browser' || backend.environment?.MEDQUEUE_BROWSER_ORIGIN !== origin ||
      data?.length !== 1 || data[0].source !== 'pgdata' || data[0].type !== 'volume' ||
      Object.keys(config.volumes ?? {}).length !== 1 || config.volumes?.pgdata?.name !== `${project}_pgdata` || config.volumes?.pgdata?.external ||
      config.volumes?.pgdata?.driver_opts || Object.keys(config.networks ?? {}).length !== 1 ||
      config.networks?.default?.name !== `${project}_default` || config.networks?.default?.external ||
      [db, backend, web].some(s => s.container_name || s.network_mode || s.privileged || s.volumes_from)) {
    throw new Error('Compose configuration did not meet the isolated topology contract.');
  }
}
export function assertPreserved(before, after) {
  const missing = before.filter(value => !after.includes(value));
  if (missing.length) throw new Error('Pre-existing Docker resources missing: ' + missing.join(', ') + '. Preserve evidence and stop.');
}
