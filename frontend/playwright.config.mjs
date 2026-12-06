import { defineConfig } from '@playwright/test';

const port = Number(process.env.PLAYSLOT_E2E_PORT);
const backend = process.env.BACKEND_PROXY_TARGET;
if (
  !Number.isInteger(port) ||
  port < 1 ||
  port > 65535 ||
  !/^http:\/\/127\.0\.0\.1:\d+$/.test(backend ?? '')
) {
  throw new Error('Run the Playwright suite through CustomerJourneyIT.');
}

const url = `http://127.0.0.1:${port}`;
export default defineConfig({
  testDir: './e2e',
  testMatch: '**/*.e2e.mjs',
  workers: 1,
  timeout: 120000,
  expect: { timeout: 15000 },
  use: {
    baseURL: url,
    actionTimeout: 20000,
    channel: process.env.PLAYSLOT_E2E_BROWSER_CHANNEL || undefined,
    trace: 'retain-on-failure',
    screenshot: 'only-on-failure',
  },
  webServer: {
    command: `node node_modules/vite/bin/vite.js --port ${port} --bypass-lock`,
    url,
    timeout: 45000,
    reuseExistingServer: false,
    env: {
      BACKEND_PROXY_TARGET: backend,
      VITE_API_BASE_URL: '/api/v1',
      VITE_HEALTH_URL: '/actuator/health',
    },
  },
});
