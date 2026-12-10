import { defineConfig } from '@playwright/test';
import { validOrigin } from './scripts/isolation.mjs';

// Never accept a hosted target or implicitly use the normal development port.
const origin = process.env.MQ_E2E_ORIGIN;
const listing = process.argv.includes('--list');
if (!listing && (!validOrigin(origin) || !/^medqueue-4d-[0-9a-f]{24}$/.test(process.env.MQ_E2E_ISOLATED ?? '') ||
    !process.env.MQ_E2E_ADMIN_PASSWORD)) {
  throw new Error('Use only the isolated verification runner with synthetic credentials.');
}
export default defineConfig({
  testDir: './tests',
  testMatch: '**/*.spec.mjs',
  workers: 1, // Existing shared peer and per-account login limits remain enabled.
  fullyParallel: false,
  retries: 0,
  forbidOnly: true,
  timeout: 90_000,
  expect: { timeout: 15_000 },
  reporter: [['./scripts/safe-reporter.mjs']],
  use: {
    baseURL: origin,
    browserName: 'chromium',
    trace: 'off', screenshot: 'off', video: 'off',
    serviceWorkers: 'block',
  },
});
