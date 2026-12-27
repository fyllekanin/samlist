import { expect, type Page } from '@playwright/test';
import { test } from './fixtures';
import { addItem, createChecklist, openAsGuest } from './support';

/** Turns the open checklist into a grocery list (grouped by aisle). */
async function makeGrocery(page: Page): Promise<void> {
  await page.getByTestId('list-settings').click();
  await page.getByTestId('category-select').selectOption({ label: 'Grocery store' });
  await page.getByTestId('list-settings').click();
  await expect(page.getByTestId('list-menu')).toBeHidden();
  await expect(page.getByTestId('add-item-input')).toHaveAttribute('placeholder', /2 liter milk/);
}

/** Aisle headings of the open list with the items under each, in order. */
function aisleGroups(page: Page): Promise<Record<string, string[]>> {
  return page.locator('.nx-aisle-title, [data-testid="list-item"]').evaluateAll((els) => {
    const out: Record<string, string[]> = {};
    let current = '';
    for (const el of els) {
      if (el.classList.contains('nx-aisle-title')) {
        current = (el.firstChild?.textContent ?? '').trim();
        out[current] = [];
      } else {
        const input = el.querySelector('textarea.nx-item-input') as HTMLTextAreaElement | null;
        out[current].push((input ? input.value : el.querySelector('.nx-item-formatted span')?.textContent ?? '').trim());
      }
    }
    return out;
  });
}

const picker = (page: Page, item: string) => page.getByRole('combobox', { name: `Store aisle: ${item}` });

test('moving a grocery item to another aisle is remembered, in every grocery list', async ({ browser }) => {
  const { page } = await openAsGuest(browser);
  await page.goto('/');
  await page.getByTestId('landing-start-local').click();
  await createChecklist(page, 'Groceries', ['Milk', 'Bananas']);
  await makeGrocery(page);
  await expect.poll(() => aisleGroups(page)).toEqual({ Produce: ['Bananas'], 'Dairy & Chilled': ['Milk'] });
  await expect(picker(page, 'Milk').locator('option').first()).toHaveText('Automatic (Dairy & Chilled)');

  // Their shop keeps milk with the drinks
  await picker(page, 'Milk').selectOption('drinks');
  await expect(page.getByText('“Milk” now goes in Drinks')).toBeVisible();
  await expect.poll(() => aisleGroups(page)).toEqual({ Produce: ['Bananas'], Drinks: ['Milk'] });

  // Undo puts it back
  await page.getByRole('button', { name: 'Undo' }).click();
  await expect.poll(() => aisleGroups(page)).toEqual({ Produce: ['Bananas'], 'Dairy & Chilled': ['Milk'] });
  await picker(page, 'Milk').selectOption('drinks');

  // Kept after a reload
  await page.reload();
  await page.getByTestId('nav-note').filter({ hasText: 'Groceries' }).first().click();
  await expect.poll(() => aisleGroups(page)).toEqual({ Produce: ['Bananas'], Drinks: ['Milk'] });

  // Applies in another grocery list too, whatever the quantity
  await createChecklist(page, 'Weekend', ['Bread']);
  await makeGrocery(page);
  await addItem(page, '2 liter milk');
  await expect.poll(() => aisleGroups(page)).toEqual({ Bakery: ['Bread'], Drinks: ['Milk'] });
  await expect(page.getByRole('button', { name: 'Amount: 2 liter, Milk' })).toHaveText('2 liter');

  // Back to automatic
  await picker(page, 'Milk').selectOption('');
  await expect.poll(() => aisleGroups(page)).toEqual({ Bakery: ['Bread'], 'Dairy & Chilled': ['Milk'] });
});
