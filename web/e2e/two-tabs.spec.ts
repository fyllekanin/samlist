import { expect, type Page } from '@playwright/test';
import { test } from './fixtures';
import { FakeDropbox } from './fakes/fake-dropbox';
import { addItem, createChecklist, createShareLink, expectItems, openAsCloudUser, openAsGuest, openList } from './support';

/** Samlist open in two tabs of one browser: they share its storage, and neither may lose what the other one made. */

const navNote = (page: Page, title: string) => page.getByTestId('nav-note').filter({ hasText: title });

test('lists made in one tab appear in the other, and neither tab erases them', async ({ browser }) => {
  const { context, page: first } = await openAsGuest(browser);
  await first.goto('/');
  await first.getByTestId('landing-start-local').click();
  await createChecklist(first, 'Home', ['Milk']);

  const second = await context.newPage();
  await second.goto('/');
  await createChecklist(second, 'Made in second', ['Bread']);
  await expect(navNote(first, 'Made in second')).toBeVisible();

  await openList(first, 'Home');
  await addItem(first, 'Eggs');
  await openList(second, 'Home');
  await expectItems(second, ['Milk', 'Eggs']);

  await second.reload();
  await openList(second, 'Made in second');
  await expectItems(second, ['Bread']);
  await openList(second, 'Home');
  await expectItems(second, ['Milk', 'Eggs']);
});

test('typing in one tab is not disturbed by another tab saving', async ({ browser }) => {
  const { context, page: first } = await openAsGuest(browser);
  await first.goto('/');
  await first.getByTestId('landing-start-local').click();
  await createChecklist(first, 'Home', ['Milk']);
  const second = await context.newPage();
  await second.goto('/');
  await openList(second, 'Home');

  await first.getByTestId('add-item-input').fill('half typed');
  await addItem(second, 'Eggs');
  await expectItems(first, ['Milk', 'Eggs']);
  await expect(first.getByTestId('add-item-input')).toHaveValue('half typed');
  await first.getByTestId('add-item-input').press('Enter');
  await expectItems(second, ['Milk', 'Eggs', 'half typed']);
});

test('a shared list opened in a new tab survives edits in the tab that was already open', async ({ browser }) => {
  const olivia = await openAsCloudUser(browser, new FakeDropbox({ displayName: 'Olivia Owner', email: 'olivia@example.test' }));
  await createChecklist(olivia.page, 'Party', ['Cake']);
  const url = await createShareLink(olivia.page);
  await createChecklist(olivia.page, 'Trip', ['Tent']);
  const url2 = await createShareLink(olivia.page);

  const { context, page: first } = await openAsGuest(browser);
  await first.goto(url);
  await expect(first.getByTestId('list-title')).toHaveValue('Party');

  const second = await context.newPage();
  await second.goto(url2);
  await expect(second.getByTestId('list-title')).toHaveValue('Trip');
  await expect(navNote(first, 'Trip')).toBeVisible();

  // Leaving one list saves the first tab's whole record of links
  await addItem(first, 'Candles');
  await second.close();
  await first.reload();
  await openList(first, 'Trip');
  await addItem(first, 'Sleeping bag');
  await expectItems(olivia.page, ['Tent', 'Sleeping bag']);
});

test('a list left in one tab does not come back from the other', async ({ browser }) => {
  const olivia = await openAsCloudUser(browser, new FakeDropbox({ displayName: 'Olivia Owner', email: 'olivia@example.test' }));
  await createChecklist(olivia.page, 'Party', ['Cake']);
  const url = await createShareLink(olivia.page);

  const { context, page: first } = await openAsGuest(browser);
  await first.goto(url);
  await expect(first.getByTestId('list-title')).toHaveValue('Party');
  await createChecklist(first, 'Mine', ['Soap']);
  const second = await context.newPage();
  await second.goto('/');
  await openList(second, 'Party');
  second.once('dialog', (d) => void d.accept()); // somebody else's list: it asks first
  await second.getByTestId('list-settings').click();
  await second.getByTestId('delete-list').click();
  await expect(navNote(second, 'Party')).toHaveCount(0);
  await expect(navNote(first, 'Party')).toHaveCount(0);

  await openList(first, 'Mine');
  await addItem(first, 'Towels');
  await first.reload();
  await expect(navNote(first, 'Mine')).toBeVisible();
  await expect(navNote(first, 'Party')).toHaveCount(0);
});

test('says so when the browser has no room left for lists', async ({ browser }) => {
  const { page } = await openAsGuest(browser);
  await page.goto('/');
  await page.getByTestId('landing-start-local').click();
  await createChecklist(page, 'Home', ['Milk']);
  await expect(page.getByTestId('storage-full-banner')).toHaveCount(0);
  await page.evaluate(() => {
    const real = Storage.prototype.setItem;
    Storage.prototype.setItem = function (key, value) {
      if ((window as any).full !== false) throw new DOMException('full', 'QuotaExceededError');
      real.call(this, key, value);
    };
  });
  await addItem(page, 'Eggs');
  await expect(page.getByTestId('storage-full-banner')).toBeVisible();
  await page.evaluate(() => ((window as any).full = false));
  await addItem(page, 'Bread');
  await expect(page.getByTestId('storage-full-banner')).toHaveCount(0);
});
