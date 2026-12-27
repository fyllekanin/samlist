import { test as base } from '@playwright/test';

/**
 * As Playwright's own `test`, but every window a test opened is closed after it. The browser is shared by all tests that
 * run in one worker, so windows left open kept running (and syncing): over 1 GB per worker, until GitHub's machine gave up.
 */
export const test = base.extend<{ closeWindows: void }>({
  closeWindows: [
    async ({ browser }, use) => {
      await use();
      await Promise.all(browser.contexts().map((context) => context.close()));
    },
    { auto: true },
  ],
});
