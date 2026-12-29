import { expect, type Page } from '@playwright/test';
import { test } from './fixtures';
import { createChecklist, createList, createShareLink, expectItems, openAsGuest } from './support';

const row = (page: Page, name: string) => page.getByTestId('list-item').filter({ has: page.getByRole('button', { name: new RegExp(`^(Amount|Details): (.*, )?${name}$`), includeHidden: true }) });
const amountOf = (page: Page, name: string) => row(page, name).getByTestId('item-amount');
const savedText = (page: Page) => page.evaluate(() => JSON.parse(localStorage.getItem('samlist_web_notes_v1')!)[0].rawMarkdown as string);

async function start(page: Page): Promise<void> {
  await page.goto('/');
  await page.getByTestId('landing-start-local').click();
}

test('an ordinary checklist: choosing, changing and removing an amount, for everyone on the list', async ({ browser }) => {
  const { page } = await openAsGuest(browser);
  await start(page);
  await createChecklist(page, 'Packing', ['3 days of socks', 'Water', 'Call mum — tomorrow']);
  await expectItems(page, ['3 days of socks', 'Water', 'Call mum — tomorrow']); // nothing people write is rearranged
  const friend = await openAsGuest(browser);
  await friend.page.goto(await createShareLink(page));

  await expect(amountOf(page, 'Water')).toBeHidden();
  await row(page, 'Water').locator('textarea').click();
  await amountOf(page, 'Water').click();
  await expect(page.getByTestId('amount-value')).toHaveValue('1');
  await page.getByTestId('amount-more').click();
  await page.getByRole('button', { name: 'bottle', exact: true }).click();
  await expect(page.getByTestId('amount-value')).toHaveValue('2 bottles');
  await page.getByTestId('amount-save').click();
  await expect(amountOf(page, 'Water')).toHaveText('2 bottles');
  await expect(amountOf(friend.page, 'Water')).toHaveText('2 bottles');

  // Renaming shows only the name, and the amount stays
  await row(page, 'Water').getByText('Water').click();
  await expect(page.locator('textarea:focus')).toHaveValue('Water');
  await page.keyboard.press('ControlOrMeta+A');
  await page.keyboard.type('Sparkling water');
  await page.keyboard.press('Enter');
  await expect(amountOf(page, 'Sparkling water')).toHaveText('2 bottles');
  await expect(amountOf(friend.page, 'Sparkling water')).toHaveText('2 bottles');
  await expect.poll(() => savedText(page)).toContain('- [ ] Sparkling water — 2 bottles\n');

  // Emptied and written again
  await row(page, 'Sparkling water').getByText('Sparkling water').click();
  await expect(page.locator('textarea:focus')).toHaveValue('Sparkling water');
  await page.keyboard.press('ControlOrMeta+A');
  await page.keyboard.press('Backspace');
  await page.keyboard.type('Juice - cold');
  await page.keyboard.press('Enter');
  await expect(amountOf(page, 'Juice - cold')).toHaveText('2 bottles');

  await amountOf(friend.page, 'Juice - cold').click();
  await friend.page.getByTestId('amount-remove').click();
  await expectItems(page, ['3 days of socks', 'Juice - cold', 'Call mum — tomorrow']);
  await expect(amountOf(page, 'Juice - cold')).toBeHidden();
});

test('a grocery list: typed or chosen, grouped or not, and Escape changes nothing', async ({ browser }) => {
  const { page } = await openAsGuest(browser);
  await start(page);
  await createList(page, 'grocery', 'Food');
  for (const text of ['2 bottles of water', 'flour 500g', 'Milk (Arla)']) {
    await page.getByTestId('add-item-input').fill(text);
    await page.keyboard.press('Enter');
  }
  await expect(amountOf(page, 'Water')).toHaveText('2 bottles');
  await amountOf(page, 'Flour').click();
  await page.getByTestId('amount-more').click();
  await page.getByTestId('amount-value').press('Enter');
  await expect(amountOf(page, 'Flour')).toHaveText('600 g');

  await page.getByRole('button', { name: 'Group by aisle' }).click();
  await expect(page.locator('.nx-aisle-title')).toHaveCount(0);
  await expect(amountOf(page, 'Flour')).toHaveText('600 g');
  await amountOf(page, 'Water').click();
  await page.getByTestId('amount-more').click();
  await page.keyboard.press('Escape');
  await expect(page.getByTestId('amount-dialog')).toBeHidden();
  await expect(page.getByTestId('list-title')).toBeVisible();
  await expect(amountOf(page, 'Water')).toHaveText('2 bottles');

  await row(page, 'Milk').getByText('Milk').click();
  await expect(page.locator('textarea:focus')).toHaveValue('Milk');
  await amountOf(page, 'Milk').click();
  // Opened for something else than the amount: none is made up
  await expect(page.getByTestId('item-comment')).toHaveValue('Arla');
  await page.getByTestId('item-comment').fill('Oatly (barista)');
  await page.getByTestId('amount-save').click();
  await expect.poll(() => savedText(page)).toContain('- [ ] Milk (Oatly barista)\n');
});
