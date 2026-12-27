import { expect, type Page } from '@playwright/test';
import { test } from './fixtures';
import { createList, expectItems, openAsGuest } from './support';

async function startLocal(page: Page): Promise<void> {
  await page.goto('/');
  await page.getByTestId('landing-start-local').click();
}

test('a new list is written straight through: name, Enter, first item', { tag: '@safari' }, async ({ browser }) => {
  const { page } = await openAsGuest(browser);
  await startLocal(page);
  await createList(page, 'checklist', 'Party');
  await page.keyboard.press('Enter');
  await expect(page.getByTestId('add-item-input')).toBeFocused();
  await page.keyboard.type('Cake');
  await page.keyboard.press('Enter');
  await expectItems(page, ['Cake']);
});

test('items added faster than the page redraws are all kept, each on its own', { tag: '@safari' }, async ({ browser }) => {
  const { page } = await openAsGuest(browser);
  await startLocal(page);
  await createList(page, 'checklist', 'Fast');
  // Everything within one turn, so the page cannot redraw in between
  await page.getByTestId('add-item-input').evaluate((el) => {
    const input = el as HTMLInputElement;
    for (const text of ['One', 'Two', 'Three', 'Four']) {
      input.value += text;
      input.dispatchEvent(new Event('input', { bubbles: true }));
      input.form!.dispatchEvent(new Event('submit', { bubbles: true, cancelable: true }));
    }
  });
  await expectItems(page, ['One', 'Two', 'Three', 'Four']);
  await expect(page.getByTestId('add-item-input')).toHaveValue('');
});

test('a grocery list sorts by aisle from the start, and a bare number stays a number in English', async ({ browser }) => {
  const { page } = await openAsGuest(browser);
  await startLocal(page);
  await page.getByTestId('new-list').click();
  await page.getByTestId('new-grocery').click();
  await expect(page.getByTestId('list-title')).toBeFocused();
  await page.getByTestId('add-item-input').fill('6 eggs');
  await page.getByTestId('add-item-input').press('Enter');
  await expectItems(page, ['Eggs']);
  await expect(page.getByTestId('list-item')).toContainText('6');
  await expect(page.getByTestId('list-item')).not.toContainText('6 st');
  await expect(page.locator('.nx-aisle-title')).toContainText('Dairy & Chilled');
});

test('a long item is shown in full on a phone, and stays one item when a line break is pasted into it', async ({ browser }) => {
  const { page } = await openAsGuest(browser);
  await startLocal(page);
  const long = 'Ask the neighbours if they can water the plants and feed the cat while we are away in July';
  await createList(page, 'checklist', 'Before we go');
  await page.getByTestId('add-item-input').fill(long);
  await page.getByTestId('add-item-input').press('Enter');
  await expectItems(page, [long]);
  await page.setViewportSize({ width: 360, height: 740 });
  await page.getByTestId('nav-note').click();
  const field = page.getByTestId('list-item').locator('textarea');
  await expect(field).toBeVisible();
  expect(await field.evaluate((el) => el.scrollHeight - el.clientHeight)).toBeLessThanOrEqual(1);
  expect(await field.evaluate((el) => el.clientHeight)).toBeGreaterThan(40);

  await field.fill('Water plants\nFeed cat');
  await expectItems(page, ['Water plants Feed cat']);
  await field.press('Enter');
  await expect(field).not.toBeFocused();
  await page.reload();
  await expectItems(page, ['Water plants Feed cat']);
});

test('search finds what people wrote, also in archived lists, but not the hidden settings line in the file', async ({ browser }) => {
  const { page } = await openAsGuest(browser);
  await startLocal(page);
  await createList(page, 'checklist', 'Party');
  await page.getByTestId('add-item-input').fill('Candles');
  await page.getByTestId('add-item-input').press('Enter');
  const search = page.locator('.nx-sidebar input').first();
  await search.fill('candl');
  await expect(page.getByTestId('nav-note')).toHaveCount(1);
  await search.fill('checklist');
  await expect(page.getByTestId('nav-note')).toHaveCount(0);
  await search.fill('');

  await page.getByTestId('list-settings').click();
  await page.getByTestId('archive-list').click();
  await expect(page.getByTestId('nav-note')).toHaveCount(0);
  await search.fill('candl');
  await page.locator('.nx-nav-archived').click();
  await expectItems(page, ['Candles']);
});
