import { defineConfig, devices } from '@playwright/test';
import { mkdtempSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';

/**
 * Multi-user E2E: every test drives several browser contexts (owner, guests) against
 * - the real relay worker, run locally by `wrangler dev` with throwaway storage, and
 * - the web app built with the `e2e` configuration (src/app/config/env.e2e.ts),
 * with Dropbox faked in-process (e2e/fakes/fake-dropbox.ts).
 */
const relayState = mkdtempSync(join(tmpdir(), 'samlist-e2e-relay-'));

export default defineConfig({
  testDir: './e2e',
  timeout: 60_000,
  expect: { timeout: 15_000 },
  // Three tests at a time, whichever file they are in: on a GitHub machine four was no faster. Every test has its own accounts, browser contexts and relay rooms, so they don't meet.
  fullyParallel: true,
  workers: 3,
  retries: process.env.CI ? 1 : 0,
  // On GitHub a test that only passed the second time is named on the run's page: it may be a real bug that needs a slow machine
  reporter: process.env.CI ? [['list'], ['github'], ['html', { open: 'never' }]] : 'list',
  use: {
    baseURL: 'http://localhost:4200',
    locale: 'en-US',
    trace: 'retain-on-failure',
  },
  projects: [
    { name: 'chromium', use: devices['Desktop Chrome'] },
    // Safari's engine (all browsers on iPhones use it): the basics, marked @safari. Only on request (CI does), since WebKit needs extra system libraries.
    ...(process.env.E2E_SAFARI ? [{ name: 'safari', grep: /@safari/, use: devices['Desktop Safari'] }] : []),
  ],
  webServer: [
    {
      command: `npx wrangler dev --port 8787 --ip 127.0.0.1 --persist-to "${relayState}"`,
      cwd: '../sync',
      port: 8787,
      reuseExistingServer: false,
      timeout: 120_000,
      stdout: 'ignore',
      env: { WRANGLER_HIDE_BANNER: 'true', WRANGLER_SEND_METRICS: 'false' },
    },
    {
      command: 'npx ng serve --configuration e2e --port 4200 --host localhost',
      url: 'http://localhost:4200',
      reuseExistingServer: false,
      timeout: 180_000,
    },
  ],
});
