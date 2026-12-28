import { expect } from '@playwright/test';
import { test } from './fixtures';
import { FakeDropbox } from './fakes/fake-dropbox';
import { createChecklist, createShareLink, openAsCloudUser, openAsGuest } from './support';

test('everyone sees who else has a shared list open, also people without an account', async ({ browser }) => {
  const anna = await openAsCloudUser(browser, new FakeDropbox({ displayName: 'Anna', email: 'anna@example.test' }));
  await createChecklist(anna.page, 'Camping', ['Tent', 'Stove']);
  const link = await createShareLink(anna.page);
  await expect(anna.page.getByTestId('watching')).toHaveCount(0);

  const guest = await openAsGuest(browser);
  await guest.page.goto(link);
  await expect(guest.page.getByTestId('list-item')).toHaveCount(2);
  await expect(anna.page.getByTestId('watching')).toHaveText(/Someone is viewing/);
  await expect(guest.page.getByTestId('watching')).toHaveText(/Anna is viewing/);

  await guest.page.getByTestId('add-item-input').fill('Matches');
  await expect(anna.page.getByTestId('watching')).toHaveText(/Someone is editing/);

  const second = await openAsGuest(browser);
  await second.page.goto(link);
  await expect(anna.page.getByTestId('watching')).toHaveText(/Someone \+1/);

  await guest.context.close();
  await second.context.close();
  await expect(anna.page.getByTestId('watching')).toHaveCount(0);
});
