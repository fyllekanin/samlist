import { expect, type Page } from '@playwright/test';
import { test } from './fixtures';
import { FakeDropbox } from './fakes/fake-dropbox';
import { createChecklist, openAsCloudUser } from './support';

const colId = 'nav-collection';

async function manyCollections(page: Page, count: number): Promise<void> {
  await page.evaluate(async (n) => {
    const store = (window as any).ng.getComponent(document.querySelector('sl-workspace-topbar')).store;
    for (let i = 1; i <= n; i++) await store.createCollection(`Collection ${String(i).padStart(2, '0')}`);
    store.activeCollectionId.set(null);
  }, count);
}

test('moving a list with many collections: the menu stays short, the picker scrolls and searches', async ({ browser }) => {
  const { page } = await openAsCloudUser(browser, new FakeDropbox({ displayName: 'Olivia', email: 'olivia@example.test' }));
  await createChecklist(page, 'Books', ['Atlas', 'Novel']);
  await manyCollections(page, 25);
  await page.setViewportSize({ width: 390, height: 700 });
  if (!(await page.getByTestId('list-settings').isVisible())) await page.getByTestId('nav-note').filter({ hasText: 'Books' }).click();

  await page.getByTestId('list-settings').click();
  const menu = page.getByTestId('list-menu');
  await expect(menu).toBeInViewport({ ratio: 0.99 });
  // Delete is the last thing in the menu
  await expect(menu.getByRole('button').last()).toHaveAttribute('data-testid', 'delete-list');
  await page.getByTestId('move-list').click();
  await expect(menu).toBeHidden();

  await expect(page.getByTestId('picker')).toBeInViewport({ ratio: 0.99 });
  await expect(page.getByTestId('move-to-collection')).toHaveCount(25);
  await page.getByTestId('picker-search').fill('n 17');
  await page.getByTestId('move-to-collection').click();
  await expect(page.getByTestId('picker')).toBeHidden();

  await page.getByTestId('list-settings').click();
  await page.getByTestId('move-list').click();
  await expect(page.locator('[data-testid="picker"] [aria-current]')).toContainText('Collection 17');
  await page.keyboard.press('Escape');
  await expect(page.getByTestId('picker')).toBeHidden();
  await expect(page.getByTestId('list-title')).toHaveValue('Books'); // Escape closed only the picker
});

test('a new collection can be made while moving a list, also when there is none yet', async ({ browser }) => {
  const cloud = new FakeDropbox({ displayName: 'Olivia', email: 'olivia@example.test' });
  const { page } = await openAsCloudUser(browser, cloud);
  await createChecklist(page, 'Books', ['Atlas']);
  await page.getByTestId('list-settings').click();
  await page.getByTestId('move-list').click();
  await page.getByTestId('picker-create').click();
  await page.getByTestId('collection-name-input').fill('Reading');
  await page.getByTestId('collection-name-input').press('Enter');
  await expect(page.getByTestId(colId).filter({ hasText: 'Reading' })).toBeVisible();
  await expect(page.getByTestId('list-title')).toHaveValue('Books');
  await expect.poll(() => cloud.files().has('/Samlist/Reading/Books.md')).toBe(true);
});

test('sending items to another list, and closing the menu by clicking beside it', async ({ browser }) => {
  const { page } = await openAsCloudUser(browser, new FakeDropbox({ displayName: 'Olivia', email: 'olivia@example.test' }));
  await createChecklist(page, 'Shop', ['Milk']);
  await createChecklist(page, 'Books', ['Atlas']);
  await page.getByTestId('list-settings').click();
  await page.getByTestId('list-title').click();
  await expect(page.getByTestId('list-menu')).toBeHidden();
  await page.getByTestId('list-settings').click();
  await page.getByTestId('send-items').click();
  await page.getByTestId('picker-row').filter({ hasText: 'Shop' }).click();
  await page.getByTestId('nav-note').filter({ hasText: 'Shop' }).click();
  await expect(page.getByTestId('list-item')).toHaveCount(2);
});
