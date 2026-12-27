import { expect } from '@playwright/test';
import { test } from './fixtures';
import { FakeDropbox } from './fakes/fake-dropbox';
import { addItem, createChecklist, expectItems, openAsCloudUser } from './support';

const SESSION = 'samlist_drive_session_v1';

/** Coming back after the session ran out: the lists are still here, edits are kept, one tap reconnects. */
test('an expired Dropbox session keeps your lists and edits, and reconnects in one tap', async ({ browser }) => {
  const dropbox = new FakeDropbox({ displayName: 'Olivia Owner', email: 'olivia@example.test' });
  const o = await openAsCloudUser(browser, dropbox);
  await createChecklist(o.page, 'Groceries', ['Milk']);
  await expect.poll(() => dropbox.fileContaining('Milk')).toBeTruthy();

  // Hours later: the session is out of date and can't be renewed (offline at load, or the renewal was revoked)
  await o.context.route(/^https:\/\/api\.dropboxapi\.com\/oauth2\/token/, (route) =>
    route.fulfill({ status: 400, headers: { 'access-control-allow-origin': '*' }, body: '{"error":"invalid_grant"}' })
  );
  await o.page.evaluate((key) => {
    const s = JSON.parse(localStorage.getItem(key)!);
    s.expiresAt = Date.now() - 1000;
    localStorage.setItem(key, JSON.stringify(s));
  }, SESSION);
  await o.page.reload();

  const banner = o.page.getByTestId('reconnect-banner');
  await expect(banner).toBeVisible();
  await expect(banner).toContainText('Reconnect Dropbox as olivia@example.test');
  await o.page.getByTestId('nav-note').filter({ hasText: 'Groceries' }).click();
  await expectItems(o.page, ['Milk']);
  await addItem(o.page, 'Bread');
  await o.page.waitForTimeout(1500);
  expect(dropbox.fileContaining('Bread')).toBeFalsy();

  // One tap: Dropbox's consent comes back at once, the waiting edit is uploaded
  await o.context.unroute(/^https:\/\/api\.dropboxapi\.com\/oauth2\/token/);
  await dropbox.installForSignIn(o.context);
  await o.page.getByTestId('reconnect-cloud').click();
  await expect(banner).toBeHidden();
  await expect.poll(() => dropbox.fileContaining('Bread'), { timeout: 15_000 }).toBeTruthy();
  await o.page.getByTestId('nav-note').filter({ hasText: 'Groceries' }).click();
  await expectItems(o.page, ['Milk', 'Bread']);
});

test('coming back after the Google Drive hour shows your lists and offers to reconnect the same account', async ({ browser }) => {
  const dropbox = new FakeDropbox({ displayName: 'Olivia Owner', email: 'olivia@example.test' });
  const o = await openAsCloudUser(browser, dropbox);
  await createChecklist(o.page, 'Groceries', ['Milk']);
  await o.page.waitForTimeout(1500);

  // The same browser as if signed in to Google Drive an hour ago (Google gives websites one hour, no quiet renewal)
  await o.page.evaluate((key) => {
    localStorage.setItem(
      key,
      JSON.stringify({
        provider: 'google_drive',
        accessToken: 'expired-google-token',
        expiresAt: Date.now() - 1000,
        user: { displayName: 'Olivia Owner', emailAddress: 'olivia@gmail.test' },
        clientId: 'e2e-google-client',
      })
    );
  }, SESSION);
  await o.page.reload();

  await expect(o.page.getByTestId('reconnect-banner')).toContainText('Reconnect Google Drive as olivia@gmail.test');
  await o.page.getByTestId('nav-note').filter({ hasText: 'Groceries' }).click();
  await expectItems(o.page, ['Milk']);
  // Still remembered after another reload
  await o.page.reload();
  await expect(o.page.getByTestId('reconnect-banner')).toBeVisible();
});
