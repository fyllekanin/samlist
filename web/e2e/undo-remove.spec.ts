import { expect } from '@playwright/test';
import { test } from './fixtures';
import { FakeDropbox } from './fakes/fake-dropbox';
import { createChecklist, createShareLink, expectItems, openAsCloudUser, openAsGuest, showDone } from './support';

test('undo puts a removed item, and cleared ones, back where they were, for everyone', async ({ browser }) => {
  const o = await openAsCloudUser(browser, new FakeDropbox({ displayName: 'Olivia', email: 'olivia@example.test' }));
  await createChecklist(o.page, 'Order', ['One', 'Two', 'Three', 'Four']);
  const guest = await openAsGuest(browser);
  await guest.page.goto(await createShareLink(o.page));
  await expectItems(guest.page, ['One', 'Two', 'Three', 'Four']);

  await o.page.getByRole('button', { name: 'Delete Two' }).click();
  await expectItems(guest.page, ['One', 'Three', 'Four']);
  await o.page.getByRole('status').getByRole('button', { name: 'Undo' }).click();
  await expectItems(o.page, ['One', 'Two', 'Three', 'Four']);
  await expectItems(guest.page, ['One', 'Two', 'Three', 'Four']);

  for (const text of ['One', 'Three']) await o.page.getByRole('checkbox', { name: text }).click();
  await o.page.getByRole('button', { name: /clear/i }).click();
  await expectItems(o.page, ['Two', 'Four']);
  await o.page.getByRole('status').getByRole('button', { name: 'Undo' }).click();
  await showDone(o.page);
  await o.page.getByRole('button', { name: /uncheck/i }).click();
  await expectItems(o.page, ['One', 'Two', 'Three', 'Four']);
});
