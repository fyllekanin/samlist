import { expect } from '@playwright/test';
import { test } from './fixtures';
import { createChecklist, expectItems, openAsGuest } from './support';

/**
 * Sharing is by link only. A list shared by email in an older version still shows its people, plus a card that moves
 * them to a link ("Switch to a link and send it").
 */
test('a list shared by email offers to switch to a link, which then works for a guest', async ({ browser }) => {
  const o = await openAsGuest(browser);
  await o.page.goto('/');
  await o.page.getByTestId('landing-start-local').click();
  await createChecklist(o.page, 'Old share', ['Milk']);

  // As if shared by email before: the list knows its people
  await o.page.evaluate(() => {
    const key = 'samlist_web_notes_v1';
    const notes = JSON.parse(localStorage.getItem(key) ?? '[]') as Array<Record<string, unknown>>;
    for (const n of notes) {
      if (n['title'] === 'Old share') {
        n['sharedWith'] = ['partner@example.test'];
        n['shareDirection'] = 'shared_by_me';
      }
    }
    localStorage.setItem(key, JSON.stringify(notes));
  });
  await o.page.reload();
  await o.page.getByTestId('nav-note').filter({ hasText: 'Old share' }).click();

  await o.page.getByTestId('open-share').click();
  const dialog = o.page.getByRole('dialog');
  await expect(dialog).toContainText('partner@example.test');
  await expect(dialog.locator('input[type="email"]')).toHaveCount(0);
  await expect(o.page.getByTestId('share-migrate')).toBeVisible();

  await o.page.getByTestId('share-migrate-create').click();
  await expect(o.page.getByTestId('share-migrate-send')).toBeVisible();
  const url = await o.page.getByTestId('share-link-url').inputValue();
  expect(url).toMatch(/\/s\/[A-Za-z0-9_-]+#[A-Za-z0-9_-]+$/);
  await o.page.keyboard.press('Escape');

  const guest = await openAsGuest(browser);
  await guest.page.goto(url);
  await expectItems(guest.page, ['Milk']);
});
