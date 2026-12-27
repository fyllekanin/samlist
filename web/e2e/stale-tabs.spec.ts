import { expect, type Browser, type Page } from '@playwright/test';
import { test } from './fixtures';
import type { FakeCloud } from './fakes/fake-cloud';
import { FakeDrive } from './fakes/fake-drive';
import { FakeDropbox } from './fakes/fake-dropbox';
import { createChecklist, createShareLink, openAsCloudUser, openAsGuest, openList, type Person } from './support';

/**
 * A tab or device only knows what it has loaded. A list or collection it doesn't have may just have been made elsewhere,
 * so it must never stop its link or take it out for everyone; and one list must never get two links.
 */
const clouds: Record<string, (name: string) => FakeCloud> = {
  'Google Drive': (name) => new FakeDrive({ displayName: name, email: `${name}@example.test` }),
  Dropbox: (name) => new FakeDropbox({ displayName: name, email: `${name}@example.test` }),
};
const RELAY = 'http://localhost:8787';
const SESSION = 'samlist_drive_session_v1';

const aside = (page: Page) => page.locator('aside');

async function shareTrip(page: Page, lists: string[]): Promise<string> {
  await page.getByTestId('new-list').click();
  await page.getByTestId('new-collection').click();
  await page.getByTestId('collection-name-input').fill('Trip');
  await page.getByTestId('collection-name-input').press('Enter');
  await expect(aside(page).getByTestId('collection-title')).toHaveText('Trip');
  for (const title of lists) await createChecklist(page, title, ['Tent']);
  await aside(page).getByTestId('collection-share').click();
  await page.getByTestId('share-link-create').click();
  const input = page.getByTestId('share-link-url');
  await expect(input).toHaveValue(/\/c\//);
  const url = await input.inputValue();
  await page.keyboard.press('Escape');
  return url;
}

async function linkStatus(page: Page, url: string): Promise<number> {
  return (await page.request.get(`${RELAY}/share/${new URL(url).pathname.split('/').pop()}`)).status();
}

/** The names of the lists in "Trip", after loading the page again */
async function tripLists(page: Page): Promise<string[]> {
  await page.reload();
  await expect(page.getByTestId('new-list')).toBeVisible();
  const title = aside(page).getByTestId('collection-title');
  const inside = await expect(title).toHaveText('Trip', { timeout: 1500 }).then(() => true, () => false);
  if (!inside) await page.getByTestId('nav-collection').filter({ hasText: 'Trip' }).click({ timeout: 3000 });
  await expect(title).toHaveText('Trip');
  await page.waitForTimeout(1500);
  const texts = await aside(page).getByTestId('nav-note').allInnerTexts();
  return texts.map((t) => t.split('\n')[0].trim()).sort();
}

const expectTrip = (page: Page, names: string[]) =>
  expect(async () => expect(await tripLists(page)).toEqual(names)).toPass({ timeout: 30_000 });

/** The tab has been connected in this visit: on Google Drive after "Reconnect", as after its one hour */
async function connectAgain(page: Page): Promise<void> {
  const isGoogle = await page.evaluate((key) => {
    const s = JSON.parse(localStorage.getItem(key)!);
    if (s.provider !== 'google_drive') return false;
    localStorage.setItem(key, JSON.stringify({ ...s, expiresAt: Date.now() - 1000 }));
    return true;
  }, SESSION);
  await page.reload();
  if (isGoogle) {
    await page.getByTestId('reconnect-banner').getByRole('button').first().click();
    await expect(page.getByTestId('reconnect-banner')).toBeHidden();
  }
  await page.waitForTimeout(1500);
}

/** Back to a tab that was open all the time */
async function comeBack(page: Page): Promise<void> {
  for (let i = 0; i < 2; i++) {
    await page.evaluate(() => document.dispatchEvent(new Event('visibilitychange')));
    await page.waitForTimeout(2500);
  }
}

async function olderWindow(browser: Browser, owner: Person, cloud: FakeCloud, where: 'tab' | 'device'): Promise<Page> {
  let page: Page;
  if (where === 'tab') {
    page = await owner.context.newPage();
    await page.goto('/');
  } else {
    page = (await openAsCloudUser(browser, cloud)).page;
  }
  await expect(page.getByTestId('new-list')).toBeVisible();
  await connectAgain(page);
  return page;
}

for (const [cloudName, makeCloud] of Object.entries(clouds)) {
  test.describe(cloudName, () => {
    test.setTimeout(100_000);

    for (const where of ['tab', 'device'] as const) {
      test(`an older ${where} of yours leaves a list and a collection shared meanwhile alone`, async ({ browser }) => {
        const cloud = makeCloud('olivia');
        const o = await openAsCloudUser(browser, cloud);
        const older = await olderWindow(browser, o, cloud, where);

        await createChecklist(o.page, 'Solo', ['Milk']);
        const listUrl = await createShareLink(o.page);
        const tripUrl = await shareTrip(o.page, ['Packing']);
        await o.page.waitForTimeout(3000);
        await o.page.close();

        await comeBack(older);
        expect(await linkStatus(older, listUrl)).toBe(200);
        expect(await linkStatus(older, tripUrl)).toBe(200);
        // And it catches up by itself
        await expect(older.getByTestId('nav-collection').filter({ hasText: 'Trip' })).toBeVisible();
        const g = await openAsGuest(browser);
        await g.page.goto(tripUrl);
        await expectTrip(g.page, ['Packing']);
      });
    }

    test('an older tab of a guest takes nothing out of a collection joined in a new tab', async ({ browser }) => {
      const o = await openAsCloudUser(browser, makeCloud('olivia'));
      const url = await shareTrip(o.page, ['Packing']);
      const g = await openAsCloudUser(browser, makeCloud('gustav'));
      await connectAgain(g.page);
      const join = await g.context.newPage();
      await join.goto(url);
      await expect(join.getByTestId('nav-note').filter({ hasText: 'Packing' })).toBeVisible();
      await join.waitForTimeout(3000);
      await join.close();

      await comeBack(g.page);
      await expectTrip(o.page, ['Packing']);
      await expectTrip(g.page, ['Packing']);
    });

    for (const minutes of [0, 5, 60]) {
      test(`a new list whose link your other devices never heard of shows up once (opened ${minutes} min later)`, async ({ browser }) => {
        const cloud = makeCloud('olivia');
        const o = await openAsCloudUser(browser, cloud);
        const url = await shareTrip(o.page, ['Packing']);
        await o.page.waitForTimeout(3000);
        const g = await openAsGuest(browser);
        await g.page.goto(url);
        await expect(g.page.getByTestId('nav-note').filter({ hasText: 'Packing' })).toBeVisible();

        // The link records never reach the cloud from here on, as when a phone puts the app to sleep
        let lost = 0;
        await o.page.route(/googleapis|dropboxapi/, (route) => {
          const isRecord = route.request().method() !== 'GET' && /ownerToken/.test(route.request().postData() ?? '');
          if (!isRecord) return route.fallback();
          lost++;
          return route.abort();
        });
        await createChecklist(o.page, 'Dinner', ['Pasta']);
        await o.page.waitForTimeout(4500);
        expect(lost).toBeGreaterThan(0);
        await o.page.close();

        const later = await browser.newContext();
        await cloud.install(later);
        await later.addInitScript((ms) => {
          const now = Date.now.bind(Date);
          Date.now = () => now() + ms;
        }, minutes * 60_000);
        const second = await later.newPage();
        await second.goto('/');
        // Google signs websites out after an hour
        if (cloudName === 'Google Drive' && minutes >= 60) await second.getByTestId('reconnect-banner').getByRole('button').first().click();
        await expect(second.getByTestId('nav-collection').filter({ hasText: 'Trip' })).toBeVisible();
        await second.waitForTimeout(8000);
        await expectTrip(second, ['Dinner', 'Packing']);
        await expectTrip(g.page, ['Dinner', 'Packing']);

        if (minutes > 0) {
          // The other device goes on with the very same link: what it writes reaches the guest
          await openList(second, 'Dinner');
          await second.getByTestId('add-item-input').fill('Cream');
          await second.getByTestId('add-item-input').press('Enter');
          await second.waitForTimeout(3000);
          await expectTrip(g.page, ['Dinner', 'Packing']);
          await openList(g.page, 'Dinner');
          await expect(g.page.getByTestId('list-item')).toHaveCount(2);
        }
        await later.close();
      });
    }

    test('a list deleted on another device still stops its link', async ({ browser }) => {
      const cloud = makeCloud('olivia');
      const o = await openAsCloudUser(browser, cloud);
      await createChecklist(o.page, 'Solo', ['Milk']);
      const url = await createShareLink(o.page);
      await o.page.waitForTimeout(3000);
      cloud.deleteElsewhere([...cloud.files().keys()].find((path) => path.endsWith('Solo.md'))!);
      await expect(async () => {
        await o.page.reload();
        await o.page.waitForTimeout(3000);
        expect(await linkStatus(o.page, url)).toBe(404);
      }).toPass({ timeout: 25_000 });
    });
  });
}
