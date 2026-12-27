import { expect, type Page } from '@playwright/test';
import { test } from './fixtures';
import { FakeDropbox } from './fakes/fake-dropbox';
import { addItem, createChecklist, createList, openAsCloudUser, openList } from './support';

/** The website on a phone: the width belongs to what people wrote, in every language. */

const olivia = { displayName: 'Olivia Owner', email: 'olivia@example.test' };
const LONG_NAME = 'Packlista för sommarsemestern i fjällen';
const LONG_ITEM = 'Regnkläder till hela familjen och extra strumpor';

async function expectFits(page: Page): Promise<void> {
  const outside = await page.evaluate(() => {
    const found = [...document.querySelectorAll<HTMLElement>('button, input, textarea, select, a')].filter((el) => {
      const r = el.getBoundingClientRect();
      return r.width > 0 && (r.right > innerWidth + 1 || r.left < -1);
    });
    return { pageWidth: document.documentElement.scrollWidth - innerWidth, found: found.map((el) => el.outerHTML.slice(0, 120)) };
  });
  expect(outside.found).toEqual([]);
  expect(outside.pageWidth).toBeLessThanOrEqual(0);
}

/** Everything written in it can be seen */
async function expectShownWhole(page: Page, testId: 'list-title' | 'item'): Promise<void> {
  const field = testId === 'item' ? page.getByTestId('list-item').filter({ has: page.locator('textarea') }).last().locator('textarea') : page.getByTestId(testId);
  await expect.poll(() => field.evaluate((el) => el.scrollHeight - el.clientHeight + Math.max(0, el.scrollWidth - el.clientWidth))).toBeLessThanOrEqual(1);
}

for (const [lang, width] of [['sv', 375], ['de', 320], ['fi', 320]] as const) {
  test(`lists and collections fit on a phone (${lang}, ${width})`, async ({ browser }) => {
    const o = await openAsCloudUser(browser, new FakeDropbox(olivia));
    const page = o.page;
    await page.evaluate((l) => localStorage.setItem('samlist_lang', l), lang);
    await page.reload();
    await createChecklist(page, LONG_NAME, ['Tandborste', LONG_ITEM]);
    await page.getByTestId('new-list').click();
    await page.getByTestId('new-collection').click();
    await page.getByTestId('collection-name-input').fill('Hem & hushåll');
    await page.getByTestId('collection-name-input').press('Enter');
    await expect(page.locator('aside').getByTestId('collection-title')).toBeVisible();
    await createList(page, 'grocery', 'Veckohandling');
    for (const item of ['2 liter mjölk', 'Laktosfri vispgrädde från Arla']) await addItem(page, item);

    await page.setViewportSize({ width, height: 700 });
    await page.goto('/');
    await expectFits(page);

    // A collection: its lists first, the controls when asked for
    await page.getByTestId('nav-collection').click();
    await expect(page.getByTestId('collection-delete')).toBeHidden();
    await page.getByTestId('collection-settings').click();
    await expect(page.getByTestId('collection-delete')).toBeVisible();
    await expectFits(page);

    await openList(page, 'Veckohandling');
    await expect(page.getByTestId('aisle-select').first()).toBeHidden();
    await expectFits(page);
    await page.getByTestId('list-item').last().locator('.nx-item-formatted, textarea').first().click();
    await expect(page.getByTestId('aisle-select').filter({ visible: true })).toHaveCount(1);
    await expectFits(page);

    await page.goto('/');
    await openList(page, LONG_NAME);
    await expect(page.locator('sl-workspace-topbar')).toHaveCount(0);
    await expectShownWhole(page, 'list-title');
    await expectShownWhole(page, 'item');
    await expect(page.locator('.nx-row-move').first()).toBeHidden();
    await page.getByTestId('list-item').last().locator('textarea').click();
    await expect(page.locator('.nx-row-move').filter({ visible: true })).toHaveCount(2);
    await expectFits(page);
    // The arrows work while the item is being edited, as they are only there then
    await page.locator('.nx-row-move').filter({ visible: true }).first().click();
    await expect(page.getByTestId('list-item').first().locator('textarea')).toHaveValue(LONG_ITEM);
  });
}

test('long names and items are shown whole in browsers without automatic height', async ({ browser }) => {
  const box = new FakeDropbox(olivia);
  const o = await openAsCloudUser(browser, box);
  await createChecklist(o.page, LONG_NAME, ['Tandborste', LONG_ITEM]);
  await expect.poll(() => box.fileContaining(LONG_ITEM)).toBeTruthy();

  const phone = await openAsCloudUser(browser, box);
  await phone.context.addInitScript(() => {
    const supports = CSS.supports.bind(CSS) as (...a: string[]) => boolean;
    Object.assign(CSS, { supports: (...a: string[]) => a[0] !== 'field-sizing' && supports(...a) });
  });
  await phone.page.setViewportSize({ width: 375, height: 700 });
  await phone.page.goto('/');
  await phone.page.addStyleTag({ content: 'textarea { field-sizing: fixed !important }' });
  await openList(phone.page, LONG_NAME);
  await expectShownWhole(phone.page, 'list-title');
  await expectShownWhole(phone.page, 'item');
});

test('a pasted or typed line break never ends up in a list name', async ({ browser }) => {
  const o = await openAsCloudUser(browser, new FakeDropbox(olivia));
  await createChecklist(o.page, 'Food', ['Milk']);
  const title = o.page.getByTestId('list-title');
  await title.press('End');
  await title.press('Enter');
  await expect(title).toHaveValue('Food');
  await title.fill('Food\nand drinks');
  await expect(o.page.getByTestId('nav-note')).toContainText('Food and drinks');
});
