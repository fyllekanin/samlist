import { expect, type Page } from '@playwright/test';
import { test } from './fixtures';
import { FakeDropbox } from './fakes/fake-dropbox';
import { addItem, createChecklist, createCollection, createList, createShareLink, expectItems, openAsCloudUser, openAsGuest, openList, shareCollection } from './support';

const anna = () => new FakeDropbox({ displayName: 'Anna', email: 'anna@example.test' });

async function start(page: Page): Promise<void> {
  await page.goto('/');
  await page.getByTestId('landing-start-local').click();
}

/** Deletes the open list; what was asked, or null when it just went (with undo) */
async function deleteAsked(page: Page, title: string): Promise<string | null> {
  let asked: string | null = null;
  page.once('dialog', (d) => (asked = d.message()));
  await page.getByTestId('list-settings').click();
  await page.getByTestId('delete-list').click();
  await expect(page.getByTestId('nav-note').filter({ hasText: title })).toHaveCount(0);
  return asked;
}

test('deleting a list asks only when others have it, and says what happens to them', async ({ browser }) => {
  const { page } = await openAsCloudUser(browser, anna());
  await createChecklist(page, 'Mine', ['One']);
  expect(await deleteAsked(page, 'Mine')).toBeNull();
  await page.getByRole('status').getByRole('button', { name: 'Undo' }).click();
  await expect(page.getByTestId('nav-note').filter({ hasText: 'Mine' })).toBeVisible();

  await createChecklist(page, 'Dinner', ['Pasta']);
  await createShareLink(page);
  expect(await deleteAsked(page, 'Dinner')).toBe('Delete “Dinner”? It also stops being shared with the others.');

  await createCollection(page, 'Trip');
  await createChecklist(page, 'Packing', ['Tent']);
  await shareCollection(page);
  await openList(page, 'Packing');
  expect(await deleteAsked(page, 'Packing')).toBe('Delete “Packing”? It disappears from “Trip” for everyone else.');
});

test('pinned things come first, collections too, and it is remembered', async ({ browser }) => {
  const { page } = await openAsCloudUser(browser, anna());
  await createChecklist(page, 'Todo', ['One']);
  await createCollection(page, 'Home');
  await page.getByTestId('collection-pin').first().click();
  await expect(page.getByTestId('collection-pin').first()).toHaveAttribute('aria-pressed', 'true');
  await page.getByTestId('collection-back').first().click();
  await createCollection(page, 'Trip');
  await page.getByTestId('collection-back').first().click();
  for (const reload of [false, true]) {
    if (reload) await page.reload();
    await expect(page.getByTestId('pinned').getByTestId('nav-collection')).toHaveText([/Home/]);
    await expect(page.getByTestId('nav-collection')).toHaveText([/Home/, /Trip/]);
    await expect(page.getByTestId('nav-note').filter({ hasText: 'Todo' })).toContainText('Just now');
  }
});

test('groceries: a comment, favorites and what is bought every week are remembered and offered again', async ({ browser }) => {
  const { page } = await openAsGuest(browser);
  await page.clock.install();
  await start(page);
  await createList(page, 'grocery', 'Food');
  for (const item of ['2 liter milk', 'Coffee', 'Bread']) await addItem(page, item);
  const row = (name: string) => page.getByTestId('list-item').filter({ has: page.getByRole('button', { name: new RegExp(`${name}$`), includeHidden: true }) });
  const details = async (name: string) => {
    await row(name).locator('textarea').or(row(name).getByText(name, { exact: true })).first().click();
    await row(name).getByTestId('item-amount').click();
  };
  await details('Milk');
  await page.getByTestId('item-comment').fill('Arla');
  await page.getByTestId('item-favorite').check();
  await page.getByTestId('amount-save').click();
  await details('Coffee');
  await page.getByTestId('repeat-7').click();
  await page.getByTestId('amount-save').click();
  await expect(page.getByTestId('grocery-favorites')).toHaveCount(0); // both are on the list
  await expect(page.getByTestId('grocery-due')).toHaveCount(0);

  for (const name of ['Milk', 'Coffee', 'Bread']) await row(name).locator('input[type="checkbox"], [role="checkbox"]').first().click();
  await expect(page.getByTestId('grocery-favorites')).toContainText('Milk · 2 liter');
  await expect(page.getByTestId('grocery-due')).toHaveCount(0); // just bought

  await page.clock.fastForward(8 * 24 * 60 * 60_000);
  await page.reload();
  await openList(page, 'Food');
  await expect(page.getByTestId('grocery-due').getByRole('button')).toHaveText([/Coffee/]);
  await page.getByTestId('grocery-due').getByRole('button').click();
  await page.getByTestId('grocery-favorites').getByRole('button').click();
  await expect(page.getByTestId('grocery-due')).toHaveCount(0);
  await expect(page.getByTestId('grocery-favorites')).toHaveCount(0);
  const saved = await page.evaluate(() => JSON.parse(localStorage.getItem('samlist_web_notes_v1')!)[0].rawMarkdown as string);
  expect(saved).toContain('- [ ] Milk — 2 liter (Arla)');
  expect(saved).toContain('- [ ] Coffee');
  expect(saved.match(/Milk/g)).toHaveLength(1);
});

test('"New" says what each kind of list is for', async ({ browser }) => {
  const { page } = await openAsGuest(browser);
  await start(page);
  await page.getByTestId('new-list').click();
  for (const type of ['checklist', 'grocery', 'bullet', 'text', 'collection']) {
    await expect(page.getByTestId(`new-${type}`).locator('small')).not.toBeEmpty();
  }
  await page.getByTestId('new-grocery').click();
  await addItem(page, 'Milk');
  await expectItems(page, ['Milk']);
});
