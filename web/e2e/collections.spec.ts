import { expect, type Page } from '@playwright/test';
import { test } from './fixtures';
import { createChecklist, openAsGuest } from './support';

async function createCollection(page: Page, name: string): Promise<void> {
  await page.getByTestId('new-list').click();
  await page.getByTestId('new-collection').click();
  await page.getByTestId('collection-name-input').fill(name);
  await page.getByTestId('collection-name-input').press('Enter');
}

/** One loose list ("Loose") and a collection "Trip" holding "Packing"; ends at the top level in Focus. */
async function setUp(page: Page): Promise<void> {
  await page.goto('/');
  await page.getByTestId('landing-start-local').click();
  await createChecklist(page, 'Loose', ['Bread']);
  await createCollection(page, 'Trip');
  // A new collection opens like a folder
  await expect(page.locator('aside [data-testid="collection-title"]')).toHaveText('Trip');
  await createChecklist(page, 'Packing', ['Tent']);
  await page.locator('aside').getByTestId('collection-back').click();
  await expect(page.locator('aside [data-testid="collection-title"]')).toBeHidden();
}

const navNote = (page: Page, title: string) => page.getByTestId('nav-note').filter({ hasText: title });

test('collections open like folders in Focus, and Back leaves them', async ({ browser }) => {
  const { page } = await openAsGuest(browser);
  await setUp(page);

  // Top level: the collection and the loose list, not the lists inside the collection
  await expect(page.getByTestId('nav-collection').filter({ hasText: 'Trip' })).toBeVisible();
  await expect(navNote(page, 'Loose')).toBeVisible();
  await expect(navNote(page, 'Packing')).toBeHidden();

  await page.getByTestId('nav-collection').filter({ hasText: 'Trip' }).click();
  await expect(navNote(page, 'Packing')).toBeVisible();
  await expect(navNote(page, 'Loose')).toBeHidden();

  // The browser's Back steps out of the collection, Forward goes back in
  await page.goBack();
  await expect(navNote(page, 'Loose')).toBeVisible();
  await expect(navNote(page, 'Packing')).toBeHidden();
  await page.goForward();
  await expect(navNote(page, 'Packing')).toBeVisible();
  await page.locator('aside').getByTestId('collection-back').click();

  // A search looks inside collections too and says where each list is
  await page.locator('aside .nx-search-box input').fill('Pack');
  await expect(navNote(page, 'Packing').getByTestId('note-collection-tag')).toHaveText('Trip');
});

test('Board shows collections as cards; opening one, a list or switching view are undone by Back', async ({ browser }) => {
  const { page } = await openAsGuest(browser);
  await setUp(page);
  await page.getByTestId('view-board').click();

  const card = (title: string) => page.getByTestId('board-card').filter({ hasText: title });
  await expect(page.getByTestId('board-collection').filter({ hasText: 'Trip' })).toContainText('Packing');
  await expect(card('Loose')).toBeVisible();
  await expect(card('Packing')).toBeHidden();

  // Into the collection and back out
  await page.getByTestId('board-collection').filter({ hasText: 'Trip' }).click();
  await expect(page.locator('main [data-testid="collection-title"]')).toHaveText('Trip');
  await expect(card('Packing')).toBeVisible();
  await page.goBack();
  await expect(page.locator('main [data-testid="collection-title"]')).toBeHidden();
  await expect(card('Loose')).toBeVisible();

  // A list opens over the board (not in Focus); Back and Escape close it
  await card('Loose').locator('.nx-board-card-title').click();
  await expect(page.getByTestId('board-dialog')).toBeVisible();
  await expect(page.getByTestId('list-title')).toHaveValue('Loose');
  await expect(page.getByTestId('view-board')).toHaveClass(/active/);
  await page.goBack();
  await expect(page.getByTestId('board-dialog')).toBeHidden();
  await card('Loose').locator('.nx-board-card-title').click();
  await page.keyboard.press('Escape');
  await expect(page.getByTestId('board-dialog')).toBeHidden();

  // "Open in Focus" from the dialog; Back returns to the board with the list open
  await card('Loose').locator('.nx-board-card-title').click();
  await page.getByTestId('board-dialog-focus').click();
  await expect(page.getByTestId('view-focus')).toHaveClass(/active/);
  await page.goBack();
  await expect(page.getByTestId('board-dialog')).toBeVisible();
  await page.getByTestId('board-dialog-close').click();

  // The Focus -> Board switch itself is undone by Back
  await page.goBack();
  await expect(page.getByTestId('view-focus')).toHaveClass(/active/);
});

test('the open collection and list are in the address, so a reload keeps them', async ({ browser }) => {
  const { page } = await openAsGuest(browser);
  await setUp(page);

  // Focus: inside a collection with a list open
  await page.getByTestId('nav-collection').filter({ hasText: 'Trip' }).click();
  await navNote(page, 'Packing').click();
  await expect(page).toHaveURL(/[?&]c=[^&]+&l=[^&]+$/);
  await page.reload();
  await expect(page.locator('aside [data-testid="collection-title"]')).toHaveText('Trip');
  await expect(page.getByTestId('list-title')).toHaveValue('Packing');

  // Board: a list open over the board comes back too
  await page.getByTestId('view-board').click();
  await page.getByTestId('board-card').filter({ hasText: 'Packing' }).locator('.nx-board-card-title').click();
  await expect(page.getByTestId('board-dialog')).toBeVisible();
  await page.reload();
  await expect(page.getByTestId('board-dialog')).toBeVisible();
  await expect(page.getByTestId('list-title')).toHaveValue('Packing');
  await expect(page.locator('main [data-testid="collection-title"]')).toHaveText('Trip');

  // Closing it drops the list from the address; leaving the collection drops that too
  await page.getByTestId('board-dialog-close').click();
  await expect(page).not.toHaveURL(/l=/);
  await page.locator('main').getByTestId('collection-back').click();
  await expect(page).not.toHaveURL(/c=/);
});
