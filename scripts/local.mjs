import { spawnSync } from 'node:child_process';
import { randomBytes } from 'node:crypto';
import { existsSync, readFileSync, writeFileSync } from 'node:fs';
import { createConnection, createServer } from 'node:net';
import { setTimeout as delay } from 'node:timers/promises';
import { fileURLToPath } from 'node:url';

const root = fileURLToPath(new URL('../', import.meta.url));
const envFile = fileURLToPath(new URL('../.env', import.meta.url));
const windows = process.platform === 'win32';
const services = ['postgres', 'redis', 'mailpit'];
const portSettings = {
  5432: 'POSTGRES_PORT',
  6379: 'REDIS_PORT',
  1025: 'MAILPIT_SMTP_PORT',
  8025: 'MAILPIT_HTTP_PORT',
};
const localhost = '127.0.0.1';

function run([command, ...args], timeout = 30_000) {
  return spawnSync(command, args, {
    cwd: root,
    encoding: 'utf8',
    env: { ...process.env, WSL_UTF8: '1' },
    timeout,
    windowsHide: true,
  });
}

function checkTools() {
  const tools = [
    [['java', '-version'], /version\s+"21(?:[.\-+"])/, 'Java 21 is required. Put your Java 21 JDK on PATH.'],
    [['javac', '-version'], /\bjavac\s+21(?:[.\s-]|$)/, 'The Java 21 compiler is required. Install a JDK and check PATH.'],
    [windows ? ['cmd.exe', '/d', '/c', 'mvn.cmd', '-version'] : ['mvn', '-version'], /Java version:\s*21(?:[.\s,\-+]|$)/, 'Maven must be on PATH and use Java 21. Check mvn -version and JAVA_HOME.'],
    [windows ? ['cmd.exe', '/d', '/c', 'npm.cmd', '--version'] : ['npm', '--version'], /^\s*\d+\.\d+\.\d+/m, 'npm is required. Install Node.js with npm and reopen your terminal.'],
    [['git', '--version'], /git version\s+\d+/, 'Git is required. Install Git and reopen your terminal.'],
  ];
  const issues = [];
  if (Number(process.versions.node.split('.')[0]) < 22) {
    issues.push('Node.js 22 or newer is required. Install a supported LTS release.');
  }
  for (const [command, expected, guidance] of tools) {
    const result = run(command);
    if (result.status !== 0 || !expected.test(`${result.stdout}\n${result.stderr}`)) issues.push(guidance);
  }
  if (issues.length) throw new Error(`Prerequisite checks failed:\n- ${issues.join('\n- ')}`);
}

async function findDocker() {
  const candidates = [['docker']];
  if (windows) candidates.push(['wsl.exe', '-d', 'Ubuntu-24.04', '-u', 'root', '--', 'docker']);
  for (const candidate of candidates) {
    const wsl = candidate.length > 1;
    if (run([...candidate, 'compose', 'version'], wsl ? 45_000 : 15_000).status !== 0) continue;
    const attempts = wsl ? 6 : 1;
    for (let attempt = 0; attempt < attempts; attempt++) {
      if (run([...candidate, 'info', '--format', '{{.ServerVersion}}'], 8_000).status === 0) {
        console.log(wsl ? 'Using Docker in Ubuntu-24.04 (WSL 2).' : 'Docker and Compose are available.');
        return candidate;
      }
      if (attempt + 1 < attempts) await delay(2_000);
    }
  }
  throw new Error('A running Docker Engine and Compose plugin are required. Start Docker, then check `docker info` and `docker compose version`. On Windows with the PlaySlot WSL setup, check `wsl -d Ubuntu-24.04 -u root -- docker info`.');
}

function ensureEnvironment(mode) {
  if (existsSync(envFile)) return;
  if (mode === 'verify') throw new Error('Missing .env. Run `node scripts/local.mjs setup` first.');
  const template = readFileSync(new URL('../.env.example', import.meta.url), 'utf8');
  const configuration = template.replace(/^(POSTGRES_PASSWORD|REDIS_PASSWORD)=$/gm,
    (_, key) => `${key}=${randomBytes(24).toString('hex')}`);
  writeFileSync(envFile, configuration, { flag: 'wx', mode: 0o600 });
  console.log('Created ignored .env with random local passwords.');
}

function readRows(output) {
  const raw = output.trim();
  if (!raw) return [];
  if (raw.startsWith('[')) return JSON.parse(raw);
  return raw.split(/\r?\n/).map((line) => JSON.parse(line));
}

function checkPort(port, connect) {
  return new Promise((resolve, reject) => {
    if (connect) {
      const socket = createConnection({ port, host: localhost });
      socket.once('connect', () => { socket.destroy(); resolve(); });
      socket.once('error', reject);
      socket.setTimeout(3_000, () => socket.destroy(new Error('connection timed out')));
    } else {
      const server = createServer();
      server.once('error', reject);
      server.listen({ port, host: localhost }, () => server.close(resolve));
    }
  });
}

async function main() {
  const [mode, ...extraArgs] = process.argv.slice(2);
  if (!['setup', 'verify'].includes(mode) || extraArgs.length) {
    throw new Error('Usage: node scripts/local.mjs setup|verify');
  }
  checkTools();
  const docker = await findDocker();
  ensureEnvironment(mode);

  const compose = ['compose', '--env-file', '.env', '-f', 'compose.yaml'];
  function callCompose(args, guidance, timeout) {
    const result = run([...docker, ...compose, ...args], timeout);
    if (result.status !== 0) throw new Error(guidance);
    return result.stdout;
  }

  const configOutput = callCompose(['config', '--format', 'json'],
    'Compose configuration is invalid. Check that .env sets both passwords and valid, distinct host ports.');
  let config;
  try {
    config = JSON.parse(configOutput);
  } catch {
    throw new Error('Compose did not return valid configuration JSON. Check that Docker Compose supports `config --format json`.');
  }
  const endpoints = services.flatMap((service) => config.services[service].ports.map((port) => ({
    service, host: port.host_ip, published: Number(port.published), target: Number(port.target),
  })));
  const usedPorts = new Set();
  for (const { host, published, target } of endpoints) {
    if (host !== localhost || !Number.isInteger(published) || published < 1 || published > 65535 || usedPorts.has(published)) {
      throw new Error(`Set ${portSettings[target]} in .env to a unique TCP port from 1 to 65535. All ports must bind to ${localhost}.`);
    }
    usedPorts.add(published);
  }

  const status = () => readRows(callCompose(['ps', '--all', '--format', 'json'],
    'Could not read Compose service status. Check the Docker daemon and run `docker compose ps --all`.'));
  const isPublished = (rows, { service, host, published, target }) => rows.some((row) =>
    row.Service === service && row.State === 'running' && row.Publishers?.some((entry) =>
      entry.URL === host && entry.PublishedPort === published && entry.TargetPort === target && entry.Protocol === 'tcp'));

  if (mode === 'setup') {
    const existing = status();
    for (const endpoint of endpoints) {
      if (isPublished(existing, endpoint)) continue;
      try {
        await checkPort(endpoint.published, false);
      } catch (error) {
        throw new Error(`${endpoint.host}:${endpoint.published} cannot be reserved for ${endpoint.service} (${error.code ?? error.message}). Free the port or change ${portSettings[endpoint.target]} in .env.`);
      }
    }
    console.log('Starting infrastructure and waiting for health checks…');
    callCompose(['up', '-d', '--wait', '--wait-timeout', '120'],
      'Infrastructure failed to start or become healthy. Check `docker compose ps --all` and `docker compose logs`. Check registry connectivity for image pulls and port conflicts on the Docker host. For an existing PostgreSQL volume, restore the credentials it was initialized with or update them in PostgreSQL.', 900_000);
  }

  const rows = status();
  for (const service of services) {
    const row = rows.find((item) => item.Service === service);
    if (row?.State !== 'running' || row.Health !== 'healthy') {
      throw new Error(`${service} is ${row?.Health || row?.State || 'not started'}. Run setup or inspect \`docker compose logs ${service}\`.`);
    }
  }
  for (const endpoint of endpoints) {
    if (!isPublished(rows, endpoint)) {
      throw new Error(`${endpoint.service} is not publishing ${endpoint.host}:${endpoint.published} as configured. Rerun setup to apply the port settings.`);
    }
    try {
      await checkPort(endpoint.published, true);
    } catch {
      throw new Error(`${endpoint.service} is healthy but unreachable from this terminal at ${endpoint.host}:${endpoint.published}. Check Docker port forwarding, or verify from the host running Docker.`);
    }
    console.log(`${endpoint.service}: healthy and reachable at ${endpoint.host}:${endpoint.published}`);
  }
}

main().catch((error) => {
  console.error(`PlaySlot: ${error.message}`);
  process.exitCode = 1;
});
