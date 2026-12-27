import { expect, type BrowserContext, type Page } from '@playwright/test';
import { test } from './fixtures';
import { FakeDropbox } from './fakes/fake-dropbox';
import { createChecklist, createList, createShareLink, expectItems, openAsCloudUser, openAsGuest } from './support';

const box = (page: Page) => page.getByTestId('add-many-box');
const row = (page: Page, text: string) => page.getByTestId('add-many-row').filter({ hasText: text });
const copy = (page: Page, text: string) => page.evaluate((t) => navigator.clipboard.writeText(t), text);

async function open(context: BrowserContext, page: Page): Promise<void> {
  await context.grantPermissions(['clipboard-read', 'clipboard-write'], { origin: 'http://localhost:4200' });
  await page.getByTestId('open-add-many').click();
  await expect(box(page)).toBeFocused();
}

async function startLocal(page: Page): Promise<void> {
  await page.goto('/');
  await page.getByTestId('landing-start-local').click();
}

/** The AI sites, answered by us; returns the addresses that were opened */
async function fakeAiSites(context: BrowserContext): Promise<string[]> {
  const opened: string[] = [];
  await context.route(/^https:\/\/(chatgpt\.com|gemini\.google\.com|claude\.ai)\//, (route) => {
    opened.push(route.request().url());
    return route.fulfill({ contentType: 'text/html', body: '<h1>AI</h1>' });
  });
  return opened;
}

test('writing many things at once: what is on the list is not added twice, what was done comes back', async ({ browser }) => {
  const { context, page } = await openAsGuest(browser);
  await startLocal(page);
  await createChecklist(page, 'Shop', ['Milk', 'Eggs']);
  await page.getByTestId('list-item').nth(1).getByRole('checkbox').click();
  await expect(page.getByTestId('done-toggle')).toBeVisible();

  await open(context, page);
  await expect(page.getByTestId('add-many-next')).toBeDisabled();
  await box(page).fill('milk\neggs\n- bread\n\njam');
  await page.getByTestId('add-many-next').click();
  await expect(row(page, 'milk')).toContainText('Already on the list');
  await expect(row(page, 'milk').getByRole('checkbox')).not.toBeChecked();
  await expect(page.getByTestId('add-many-add')).toHaveText('Add 3');
  await row(page, 'jam').click();
  await expect(page.getByTestId('add-many-add')).toHaveText('Add 2');
  await page.getByTestId('add-many-add').click();
  await expect(page.getByTestId('add-many')).toBeHidden();
  await expectItems(page, ['Milk', 'eggs', 'bread']);
});

test('asking an AI: only the question leaves, and its answer is pasted, ticked and added', async ({ browser }) => {
  const { context, page } = await openAsGuest(browser);
  const opened = await fakeAiSites(context);
  await startLocal(page);
  await createChecklist(page, 'Secret surprise', ['Private thing']);
  await open(context, page);

  await page.getByTestId('add-many-ask').click();
  await expect(page.getByTestId('add-many-hint')).toContainText('First write what you need');
  await box(page).fill('tacos for 6 & drinks');
  await page.getByTestId('add-many-ask').click();
  await expect(page.getByTestId('add-many-question')).toContainText('tacos for 6 & drinks');
  const [ai] = await Promise.all([context.waitForEvent('page'), page.getByTestId('add-many-site').filter({ hasText: 'ChatGPT' }).click()]);
  await ai.waitForLoadState();
  const question = new URL(opened[0]).searchParams.get('q') ?? '';
  expect(question).toContain('tacos for 6 & drinks');
  expect(decodeURIComponent(opened.join())).not.toMatch(/Secret|Private/);
  await ai.close();

  // Back too early: the question itself is still what was copied
  await expect(page.getByTestId('add-many-waiting')).toBeVisible();
  await page.getByTestId('add-many-paste').click();
  await expect(page.getByTestId('add-many-hint')).toContainText('still your question');

  await copy(page, "Here's your list:\n\n**Food**\n- 12 tortillas\n- 800 g ground beef\n\nDrinks:\n- Cola\n\nEnjoy!");
  await page.getByTestId('add-many-paste').click();
  await expect(page.getByTestId('add-many-row')).toHaveCount(7);
  await expect(page.getByTestId('add-many-add')).toHaveText('Add 3');
  await page.getByTestId('add-many-add').click();
  await expectItems(page, ['Private thing', '12 tortillas', '800 g ground beef', 'Cola']);
});

test('Gemini gets the question by pasting, and an answer pasted by hand replaces the question', async ({ browser }) => {
  const { context, page } = await openAsGuest(browser);
  const opened = await fakeAiSites(context);
  await startLocal(page);
  await createList(page, 'bullet', 'Trip');
  await open(context, page);
  await box(page).fill('packing for a ski trip');
  await page.getByTestId('add-many-ask').click();
  const [ai] = await Promise.all([context.waitForEvent('page'), page.getByTestId('add-many-site').filter({ hasText: 'Gemini' }).click()]);
  await ai.waitForLoadState();
  expect(opened).toEqual(['https://gemini.google.com/app']);
  await ai.close();
  expect(await page.evaluate(() => navigator.clipboard.readText())).toContain('packing for a ski trip');
  await copy(page, '1. Skis\n2. Goggles');
  await box(page).click();
  await page.keyboard.press('ControlOrMeta+V');
  await expect(page.getByTestId('add-many-row')).toHaveText([/Skis/, /Goggles/]);
  await page.getByTestId('add-many-add').click();
  await expect(page.getByTestId('list-item')).toHaveCount(2);
});

test('going back, closing and clicking beside never lose what was written by accident', async ({ browser }) => {
  const { context, page } = await openAsGuest(browser);
  await startLocal(page);
  await createChecklist(page, 'Shop', []);
  await open(context, page);
  await box(page).fill('milk, eggs and bread');
  await page.mouse.click(5, 5);
  await expect(box(page)).toHaveValue('milk, eggs and bread');
  await page.getByTestId('add-many-next').click();
  await expect(page.getByTestId('add-many-row')).toHaveCount(3);
  await page.getByTestId('add-many-all').click();
  await expect(page.getByTestId('add-many-add')).toBeDisabled();
  await page.keyboard.press('Escape');
  await expect(box(page)).toHaveValue('milk, eggs and bread');
  await page.keyboard.press('Escape');
  await expect(page.getByTestId('add-many')).toBeHidden();
  await expect(page.getByTestId('list-title')).toHaveValue('Shop');
  await expect(page.getByTestId('list-item')).toHaveCount(0);
});

test('with a phone keyboard open, the buttons are still in reach', async ({ browser }) => {
  const { context, page } = await openAsGuest(browser);
  await startLocal(page);
  await createChecklist(page, 'Shop', []);
  await page.setViewportSize({ width: 360, height: 340 });
  await page.getByTestId('nav-note').click();
  await open(context, page);
  await box(page).fill('tacos for 6');
  for (const id of ['add-many-box', 'add-many-paste', 'add-many-ask', 'add-many-next']) {
    await expect(page.getByTestId(id)).toBeInViewport({ ratio: 0.95 });
  }
});

test('when the browser refuses to read the clipboard, it says how to paste instead', async ({ browser }) => {
  const { page } = await openAsGuest(browser);
  await startLocal(page);
  await createChecklist(page, 'Shop', []);
  await page.evaluate(() => { navigator.clipboard.readText = () => Promise.reject(new Error('no')); });
  await page.getByTestId('open-add-many').click();
  await page.getByTestId('add-many-paste').click();
  await expect(page.getByTestId('add-many-hint')).toContainText('Ctrl+V');
  await expect(box(page)).toBeFocused();
});

test('many things added to a shared list reach the others, who cannot be overwritten meanwhile', async ({ browser }) => {
  const o = await openAsCloudUser(browser, new FakeDropbox({ displayName: 'Olivia', email: 'olivia@example.test' }));
  await createChecklist(o.page, 'Party', ['Cake']);
  const url = await createShareLink(o.page);
  const g = await openAsGuest(browser);
  await g.page.goto(url);
  await expectItems(g.page, ['Cake']);
  await open(o.context, o.page);
  await box(o.page).fill(Array.from({ length: 40 }, (_, i) => `Thing ${i + 1}`).join('\n') + '\nBalloons');
  await o.page.getByTestId('add-many-next').click();
  // Someone else adds one of them while the choice is open
  await g.page.getByTestId('add-item-input').fill('Balloons');
  await g.page.getByTestId('add-item-input').press('Enter');
  await expect(row(o.page, 'Balloons')).toContainText('Already on the list', { timeout: 20000 });
  await o.page.getByTestId('add-many-add').click();
  await expect(g.page.getByTestId('list-item')).toHaveCount(42, { timeout: 20000 });
  await expect(o.page.getByTestId('list-item')).toHaveCount(42);
});

test('the hint about adding many shows until it is closed or used, then never again', async ({ browser }) => {
  const { context, page } = await openAsGuest(browser);
  await startLocal(page);
  await createChecklist(page, 'Shop', ['Milk']);
  const hint = page.getByTestId('add-many-hint');
  await expect(hint).toContainText('Add many');
  await page.reload();
  await expect(hint).toBeVisible();

  await open(context, page);
  await expect(hint).toBeHidden();
  await page.reload();
  await expect(page.getByTestId('open-add-many')).toBeVisible();
  await expect(hint).toBeHidden();
});

test('the hint about adding many can be closed', async ({ browser }) => {
  const { page } = await openAsGuest(browser);
  await startLocal(page);
  await createChecklist(page, 'Shop', ['Milk']);
  await page.getByTestId('add-many-hint-ok').click();
  await expect(page.getByTestId('add-many-hint')).toBeHidden();
});
