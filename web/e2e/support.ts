import { expect, type Browser, type BrowserContext, type Page } from '@playwright/test';
import type { FakeCloud } from './fakes/fake-cloud';

export interface Person {
  context: BrowserContext;
  page: Page;
}

/** A browser for someone signed in to a (fake) cloud, already showing their workspace. */
export async function openAsCloudUser(browser: Browser, cloud: FakeCloud): Promise<Person> {
  const context = await browser.newContext();
  await cloud.install(context);
  const page = await context.newPage();
  acceptDialogs(page);
  await page.goto('/');
  await expect(page.getByTestId('new-list')).toBeVisible();
  return { context, page };
}

/** A fresh browser with no cloud and no local data. */
export async function openAsGuest(browser: Browser): Promise<Person> {
  const context = await browser.newContext();
  const page = await context.newPage();
  acceptDialogs(page);
  return { context, page };
}

/** window.confirm prompts (leave list, stop sharing, …) are answered "OK". */
function acceptDialogs(page: Page): void {
  page.on('dialog', (dialog) => void dialog.accept());
}

export async function createChecklist(page: Page, title: string, items: string[]): Promise<void> {
  await createList(page, 'checklist', title);
  for (const item of items) await addItem(page, item);
  await expect(page.getByTestId('list-item')).toHaveCount(items.length);
}

/** Creates an empty list of the given type and names it. */
export async function createList(page: Page, type: 'checklist' | 'grocery' | 'bullet' | 'text', title: string): Promise<void> {
  await page.getByTestId('new-list').click();
  await page.getByTestId(`new-${type}`).click();
  const titleInput = page.getByTestId('list-title');
  // The editor switches to the new (untitled) list right after creating it; wait for that before typing
  await expect(titleInput).toHaveValue('');
  await expect(titleInput).toBeFocused();
  await titleInput.fill(title);
}

export async function addItem(page: Page, text: string): Promise<void> {
  const input = page.getByTestId('add-item-input');
  await input.fill(text);
  await input.press('Enter');
  await expect(input).toHaveValue('');
}

/** Opens the share dialog of the open list, creates (or reads) its link and closes the dialog. */
export async function createShareLink(page: Page): Promise<string> {
  await page.getByTestId('open-share').click();
  const create = page.getByTestId('share-link-create');
  const urlInput = page.getByTestId('share-link-url');
  await expect(create.or(urlInput)).toBeVisible();
  // Links are the only way to share: no email invites
  await expect(page.getByRole('dialog').locator('input[type="email"]')).toHaveCount(0);
  if (await create.isVisible()) await create.click();
  await expect(urlInput).toHaveValue(/\/s\/[A-Za-z0-9_-]+#[A-Za-z0-9_-]+$/);
  const url = await urlInput.inputValue();
  await page.keyboard.press('Escape');
  await expect(urlInput).toBeHidden();
  return url;
}

/** Expands the "done" section of the open list (if it has ticked items) so they are listed too. */
export async function showDone(page: Page): Promise<void> {
  const toggle = page.getByTestId('done-toggle');
  await expect(toggle).toBeVisible();
  if ((await toggle.getAttribute('aria-expanded')) !== 'true') await toggle.click();
}

/** Item texts of the open list, in order (ticked items only when the done section is expanded). */
export function itemTexts(page: Page): Promise<string[]> {
  return page.getByTestId('list-item').evaluateAll((rows) =>
    rows.map((row) => {
      const input = row.querySelector('textarea.nx-item-input') as HTMLTextAreaElement | null;
      const text = row.querySelector('.nx-item-formatted span, .nx-inline-text')?.textContent ?? '';
      return (input ? input.value : text).trim();
    })
  );
}

export async function expectItems(page: Page, expected: string[]): Promise<void> {
  await expect.poll(() => itemTexts(page)).toEqual(expected);
}

/** Opens a list by title from the sidebar. */
export async function openList(page: Page, title: string): Promise<void> {
  await page.getByTestId('nav-note').filter({ hasText: title }).first().click();
  await expect(page.getByTestId('list-title')).toHaveValue(title);
}

/** Random numbers that are the same every time for one seed */
export function dice(seed: number): () => number {
  let a = seed * 0x9e3779b9;
  return () => {
    a = (a + 0x6d2b79f5) | 0;
    let t = Math.imul(a ^ (a >>> 15), 1 | a);
    t = (t + Math.imul(t ^ (t >>> 7), 61 | t)) ^ t;
    return ((t ^ (t >>> 14)) >>> 0) / 4294967296;
  };
}

/** A phone on a bad line: every call to the relay takes a while, some never arrive, some answers get lost */
export async function badLine(page: Page, random: () => number, on: { bad: boolean }): Promise<void> {
  await page.context().route(/:8787\/share\//, async (route) => {
    if (!on.bad) return route.continue().catch(() => {});
    await new Promise((r) => setTimeout(r, random() * 1500));
    const luck = random();
    if (luck < 0.08) return route.abort().catch(() => {});
    if (luck < 0.14) {
      // It arrived, but the answer didn't
      await route.fetch().catch(() => {});
      return route.abort().catch(() => {});
    }
    return route.continue().catch(() => {});
  });
}

/** Calls something in the app at an exact moment, which clicking can't */
export async function inApp<T>(page: Page, act: (store: any, arg: T) => unknown, arg?: T): Promise<any> {
  await page.locator('sl-workspace-topbar').waitFor({ state: 'attached' }); // a page just opened isn't drawn yet on a slow machine
  return page.evaluate(
    ([code, arg]) => (0, eval)(`(${code})`)((window as any).ng.getComponent(document.querySelector('sl-workspace-topbar')).store, arg),
    [act.toString(), arg] as const
  );
}


export async function createCollection(page: Page, name: string): Promise<void> {
  await page.getByTestId('new-list').click();
  await page.getByTestId('new-collection').click();
  await page.getByTestId('collection-name-input').fill(name);
  await page.getByTestId('collection-name-input').press('Enter');
  await expect(page.locator('aside').getByTestId('collection-title')).toHaveText(name);
}

/** Shares the open collection by link and returns the link. */
export async function shareCollection(page: Page): Promise<string> {
  await page.locator('aside').getByTestId('collection-share').click();
  await expect(page.getByRole('dialog').locator('input[type="email"]')).toHaveCount(0);
  await page.getByTestId('share-link-create').click();
  const urlInput = page.getByTestId('share-link-url');
  await expect(urlInput).toHaveValue(/\/c\/[A-Za-z0-9_-]+#[A-Za-z0-9_-]+$/);
  const url = await urlInput.inputValue();
  await page.keyboard.press('Escape');
  await expect(urlInput).toBeHidden();
  return url;
}
