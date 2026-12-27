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
