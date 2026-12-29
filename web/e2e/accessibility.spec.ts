import AxeBuilder from '@axe-core/playwright';
import { expect, type Page } from '@playwright/test';
import { test } from './fixtures';
import { addItem, createList, openAsGuest } from './support';

/** Readable contrast, names for screen readers, reachable by keyboard: WCAG 2.2 A and AA as far as a machine can tell. */
async function expectAccessible(page: Page, what: string, part = 'html'): Promise<void> {
  // Colours fade in; measure them when they are done
  await page.evaluate(() => Promise.all(document.getAnimations().map((a) => a.finished.catch(() => {}))));
  const { violations } = await new AxeBuilder({ page })
    .include(part)
    .withTags(['wcag2a', 'wcag2aa', 'wcag21a', 'wcag21aa', 'wcag22aa'])
    .analyze();
  const found = violations.map((v) => `${v.id}: ${v.nodes.map((n) => `${n.target.join(' ')} (${n.any[0]?.message ?? n.none[0]?.message ?? n.all[0]?.message ?? ''})`).join('\n    ')}`);
  expect.soft(found, what).toEqual([]);
}

for (const scheme of ['light', 'dark'] as const) {
  for (const [device, viewport] of [
    ['computer', { width: 1280, height: 850 }],
    ['phone', { width: 375, height: 760 }],
  ] as const) {
    test(`everyone can use it: ${scheme}, ${device}`, async ({ browser }) => {
      const { page } = await openAsGuest(browser);
      await page.emulateMedia({ colorScheme: scheme, reducedMotion: 'reduce' });
      await page.setViewportSize(viewport);
      await page.goto('/');
      await page.getByTestId('landing-start-local').waitFor();
      await expectAccessible(page, 'start page');

      await page.getByTestId('landing-start-local').click();
      await expectAccessible(page, 'no lists yet');

      // Made on a big screen: on a phone the button for it is another one
      await page.setViewportSize({ width: 1280, height: 850 });
      await createList(page, 'checklist', 'Weekend');
      for (const item of ['Buy a gift', 'Call grandma', 'Wash the car']) await addItem(page, item);
      await page.getByTestId('list-item').first().locator('input[type="checkbox"], [role="checkbox"], button').first().click();
      await page.setViewportSize(viewport);
      if (!(await page.getByTestId('list-title').isVisible())) {
        await expectAccessible(page, 'the lists');
        await page.getByTestId('nav-note').click();
      }
      await expect(page.getByTestId('list-title')).toBeVisible();
      await expectAccessible(page, 'a checklist');

      await page.getByRole('textbox', { name: 'Item', exact: true }).first().click();
      await page.getByTestId('item-amount').first().click();
      await page.getByTestId('amount-more').click();
      await expectAccessible(page, 'choosing an amount');
      await page.getByTestId('amount-save').click();
      await expectAccessible(page, 'a checklist with an amount');

      await page.getByTestId('list-settings').click();
      await expectAccessible(page, "the list's menu", '[data-testid="list-menu"]'); // what it covers can't be tapped, by design
      await page.keyboard.press('Escape');

      await page.getByTestId('open-share').click();
      await expect(page.getByRole('dialog')).toBeVisible();
      await expectAccessible(page, 'sharing');
      await page.keyboard.press('Escape');

      await page.getByTestId('add-many').or(page.getByRole('button', { name: 'Add many' })).first().click();
      await expect(page.getByTestId('add-many-box')).toBeVisible();
      await expectAccessible(page, 'adding many');
      await page.keyboard.press('Escape');

      await page.setViewportSize({ width: 1280, height: 850 });
      await page.getByTestId('new-list').click();
      await page.setViewportSize(viewport);
      await expectAccessible(page, 'choosing what to make');
      await page.keyboard.press('Escape');
      await page.setViewportSize({ width: 1280, height: 850 });
      await createList(page, 'grocery', 'Food');
      for (const item of ['Milk', 'Bread']) await addItem(page, item);
      await page.setViewportSize(viewport);
      await page.getByTestId('list-item').first().locator('textarea').click();
      await page.getByTestId('list-item').first().getByTestId('item-amount').click();
      await page.getByTestId('item-favorite').check();
      await expectAccessible(page, 'the details of an item');
      await page.getByTestId('amount-save').click();
      await page.getByTestId('list-item').first().getByRole('checkbox').first().click();
      await expect(page.getByTestId('grocery-favorites')).toBeVisible();
      await expectAccessible(page, 'a grocery list with a suggestion');

      await page.goto('/privacy');
      await page.locator('.legal-card h1').waitFor();
      await expectAccessible(page, 'privacy policy');
    });
  }
}
