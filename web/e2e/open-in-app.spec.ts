import { devices, expect } from '@playwright/test';
import { test } from './fixtures';
import { FakeDropbox } from './fakes/fake-dropbox';
import { createChecklist, createShareLink, expectItems, openAsCloudUser, openAsGuest } from './support';

/** Apps with their own browser (Messenger, Instagram, …) never hand a link to the Samlist app: the page offers it. */
test('a share link opened in an Android browser offers to open it in the app; a computer gets no offer', async ({ browser }) => {
  const o = await openAsCloudUser(browser, new FakeDropbox({ displayName: 'Olivia Owner', email: 'olivia@example.test' }));
  await createChecklist(o.page, 'Groceries', ['Milk']);
  const url = new URL(await createShareLink(o.page));
  const path = url.pathname + url.hash;

  // Messenger's built-in browser on an Android phone
  const pixel = devices['Pixel 7'];
  const context = await browser.newContext({ ...pixel, userAgent: `${pixel.userAgent} [FB_IAB/Orca-Android;FBAV/450.0.0.0;]` });
  const phone = await context.newPage();
  await phone.goto(path);
  await expect(phone.getByTestId('open-in-app-banner')).toBeVisible();
  await expect(phone.getByTestId('open-in-app')).toHaveAttribute('data-app-link', `app.samlist:/${path}`);
  // The list still opens on the web too
  await expectItems(phone, ['Milk']);

  const desk = await openAsGuest(browser);
  await desk.page.goto(path);
  await expectItems(desk.page, ['Milk']);
  await expect(desk.page.getByTestId('open-in-app-banner')).toHaveCount(0);
});
