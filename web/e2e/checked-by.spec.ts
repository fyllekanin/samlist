import { expect } from '@playwright/test';
import { test } from './fixtures';
import { FakeDropbox } from './fakes/fake-dropbox';
import { createChecklist, createShareLink, openAsCloudUser, openAsGuest, openList } from './support';

test('a shared list shows who ticked what off', async ({ browser }) => {
  const box = new FakeDropbox({ displayName: 'Anna', email: 'anna@example.test' });
  const anna = await openAsCloudUser(browser, box);
  await createChecklist(anna.page, 'Party', ['Cake', 'Candles', 'Music', 'Chairs']);
  const tick = (page: typeof anna.page, name: string) => page.getByRole('checkbox', { name }).click();
  const by = (page: typeof anna.page, name: string) => page.getByTestId('list-item').filter({ hasText: name }).getByTestId('checked-by');

  // Only you: nothing to tell
  await tick(anna.page, 'Chairs');
  await anna.page.getByTestId('done-toggle').click();
  await expect(by(anna.page, 'Chairs')).toHaveCount(0);

  const guest = await openAsGuest(browser);
  await guest.page.goto(await createShareLink(anna.page));
  await tick(guest.page, 'Cake');
  await guest.page.getByTestId('done-toggle').click();
  await expect(by(guest.page, 'Cake')).toHaveText('You');
  await expect(by(anna.page, 'Cake')).toHaveText('Someone');
  await tick(anna.page, 'Candles');
  await expect(by(anna.page, 'Candles')).toHaveText('You');
  await expect(by(guest.page, 'Candles')).toHaveText('Anna');
  await expect(by(guest.page, 'Chairs')).toHaveCount(0); // done before it was shared

  // Undone and done again by someone else
  await guest.page.getByTestId('list-item').filter({ hasText: 'Candles' }).getByRole('checkbox').click();
  await expect(by(anna.page, 'Candles')).toHaveCount(0);
  await tick(guest.page, 'Candles');
  await expect(by(anna.page, 'Candles')).toHaveText('Someone');

  // Still known after a reload, and never in the file
  await guest.page.reload();
  await openList(guest.page, 'Party');
  await guest.page.getByTestId('done-toggle').click();
  await expect(by(guest.page, 'Cake')).toHaveText('You');
  expect(box.fileContaining('Cake')).not.toMatch(/Anna|Someone/);
});
