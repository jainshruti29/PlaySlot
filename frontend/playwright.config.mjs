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
const browserName = process.env.PLAYSLOT_E2E_BROWSER || 'chromium';
const channel = process.env.PLAYSLOT_E2E_BROWSER_CHANNEL || undefined;
const screen = process.env.PLAYSLOT_E2E_SCREEN || 'desktop';
if (!['chromium', 'firefox', 'webkit'].includes(browserName)) {
  throw new Error('PLAYSLOT_E2E_BROWSER must be chromium, firefox or webkit.');
}
if (!['desktop', 'mobile'].includes(screen)) {
  throw new Error('PLAYSLOT_E2E_SCREEN must be desktop or mobile.');
}
const mobile = screen === 'mobile';
const profile = (channel || browserName).replace(/[^a-z0-9-]/gi, '_');

export default defineConfig({
  testDir: './e2e',
  testMatch: '**/*.e2e.mjs',
  outputDir: `test-results/${profile}-${screen}`,
  workers: 1,
  timeout: 240000,
  expect: { timeout: 30000 },
  use: {
    baseURL: url,
    browserName,
    actionTimeout: 40000,
    channel,
    viewport: mobile ? { width: 390, height: 844 } : { width: 1280, height: 720 },
    hasTouch: mobile,
    trace: 'retain-on-failure',
    screenshot: 'only-on-failure',
  },
  webServer: {
    command: `node node_modules/vite/bin/vite.js build && node node_modules/vite/bin/vite.js preview --port ${port} --strictPort`,
    url,
    timeout: 90000,
    reuseExistingServer: false,
    env: {
      BACKEND_PROXY_TARGET: backend,
      VITE_API_BASE_URL: '/api/v1',
      VITE_HEALTH_URL: '/actuator/health',
    },
  },
});
