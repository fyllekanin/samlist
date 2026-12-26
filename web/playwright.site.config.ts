import { defineConfig, devices } from '@playwright/test';

/** Checks of the finished production build (`npm run build` first): addresses, search engine pages, offline start. */
export default defineConfig({
  testDir: './e2e-site',
  timeout: 30_000,
  fullyParallel: true,
  workers: 3,
  retries: process.env.CI ? 1 : 0,
  reporter: 'list',
  use: { baseURL: 'http://localhost:8799', trace: 'retain-on-failure', ...devices['Desktop Chrome'] },
  webServer: {
    command: 'node e2e-site/serve.mjs',
    url: 'http://localhost:8799',
    reuseExistingServer: false,
    timeout: 60_000,
    gracefulShutdown: { signal: 'SIGTERM', timeout: 5_000 },
  },
});
