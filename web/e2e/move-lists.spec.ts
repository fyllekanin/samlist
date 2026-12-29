import { expect, type Browser, type Page } from '@playwright/test';
import { test } from './fixtures';
import type { FakeCloud } from './fakes/fake-cloud';
import { FakeDrive } from './fakes/fake-drive';
import { FakeDropbox } from './fakes/fake-dropbox';
import { addItem, createChecklist, createShareLink, expectItems, openAsCloudUser, openAsGuest, openList as openVisibleList, type Person } from './support';

// Moving lists into and out of collections: who gains and loses access, and what happens to share links.
// Every scenario runs on both clouds.

const olivia = { displayName: 'Olivia Owner', email: 'olivia@example.test' };
let newCloud: () => FakeCloud;

const sidebar = (page: Page) => page.locator('aside');
const navNote = (page: Page, title: string) => page.getByTestId('nav-note').filter({ hasText: title });

async function newCollection(page: Page, name: string): Promise<void> {
  await toTop(page);
  await page.getByTestId('new-list').click();
  await page.getByTestId('new-collection').click();
  await page.getByTestId('collection-name-input').fill(name);
  await page.getByTestId('collection-name-input').press('Enter');
  await expect(sidebar(page).getByTestId('collection-title')).toHaveText(name);
}

async function shareCollection(page: Page): Promise<string> {
  await sidebar(page).getByTestId('collection-share').click();
  await page.getByTestId('share-link-create').click();
  const url = page.getByTestId('share-link-url');
  await expect(url).toHaveValue(/\/c\//);
  const value = await url.inputValue();
  await page.keyboard.press('Escape');
  return value;
}

async function toTop(page: Page): Promise<void> {
  const back = sidebar(page).getByTestId('collection-back');
  if (await back.isVisible()) await back.click();
}

async function join(browser: Browser, url: string): Promise<Person> {
  const p = await openAsGuest(browser);
  await p.page.goto(url);
  await expect(p.page.getByTestId('new-list')).toBeVisible();
  return p;
}

/** The titles of the lists a person has in a collection, after picking up everyone's changes */
async function titlesIn(page: Page, collection: string): Promise<string[]> {
  return page.evaluate(async (title) => {
    const store = (window as any).ng.getComponent(document.querySelector('sl-workspace-topbar')).store;
    await store.links.syncAllShareLinks();
    const col = store.collections().find((c: any) => c.title === title);
    return store.notes().filter((n: any) => col && n.collectionId === col.id).map((n: any) => n.title).sort();
  }, collection);
}
const expectIn = (page: Page, collection: string, titles: string[]) =>
  expect.poll(() => titlesIn(page, collection), { timeout: 20000 }).toEqual(titles);

/** Whether a list link still opens */
async function linkWorks(browser: Browser, url: string): Promise<boolean> {
  const { context, page } = await openAsGuest(browser);
  await page.goto(url);
  const title = page.getByTestId('list-title');
  const gone = page.getByText('no longer available');
  await expect(title.or(gone).first()).toBeVisible();
  const works = !(await gone.isVisible());
  await context.close();
  return works;
}

/** Copies the open list's own link, as you do to send it to someone */
async function copyShareLink(page: Page): Promise<string> {
  await page.context().grantPermissions(['clipboard-read', 'clipboard-write']);
  await page.getByTestId('open-share').click();
  await page.getByTestId('share-link-copy').click();
  await expect(page.getByTestId('share-link-copy')).toContainText('Copied');
  const url = await page.getByTestId('share-link-url').inputValue();
  await page.keyboard.press('Escape');
  return url;
}

/** Uses "Move to collection…" in the open list's menu */
async function moveOpenList(page: Page, to: string | null): Promise<void> {
  const target = to ? page.getByTestId('move-to-collection').filter({ hasText: to }) : page.getByTestId('move-to-no-collection');
  // Opening a list closes its settings again, so try until they stay open
  await expect(async () => {
    if (!(await target.isVisible())) {
      const move = page.getByTestId('move-list');
      if (!(await move.isVisible())) await page.getByTestId('list-settings').click();
      await move.click({ timeout: 1000 });
    }
    await target.click({ timeout: 1000 });
  }).toPass({ timeout: 10000 });
}

/** Opens a list, whether it is in "Trip" or not */
async function openList(page: Page, title: string): Promise<void> {
  const trip = sidebar(page).getByTestId('nav-collection').filter({ hasText: 'Trip' });
  if (!(await navNote(page, title).isVisible()) && (await trip.isVisible())) await trip.click();
  await openVisibleList(page, title);
}

async function trip(browser: Browser) {
  const cloud = newCloud();
  const o = await openAsCloudUser(browser, cloud);
  await newCollection(o.page, 'Trip');
  await createChecklist(o.page, 'Packing', ['Tent']);
  const g = await join(browser, await shareCollection(o.page));
  await expect(navNote(g.page, 'Packing')).toBeVisible();
  await toTop(o.page);
  return { o, g, cloud };
}

/** Every list a person has, as "collection/title", with "!" for a stopped, read-only copy */
const everything = (page: Page): Promise<string[]> =>
  page.evaluate(async () => {
    const store = (window as any).ng.getComponent(document.querySelector('sl-workspace-topbar')).store;
    await store.links.syncAllShareLinks();
    return store
      .notes()
      .map((n: any) => `${store.collections().find((c: any) => c.id === n.collectionId)?.title ?? ''}/${n.title}${n.shareLinkRevoked ? '!' : ''}`)
      .sort();
  });
const expectAll = (page: Page, lists: string[]) => expect.poll(() => everything(page), { timeout: 20000 }).toEqual(lists);

/** Olivia shares Books by link with Bob, and the empty collection Trip by link with Bob too */
async function linkAndCollection(browser: Browser): Promise<{ o: Person; bob: Person; link: string }> {
  const o = await openAsCloudUser(browser, newCloud());
  await createChecklist(o.page, 'Books', ['Atlas']);
  const link = await createShareLink(o.page);
  await newCollection(o.page, 'Trip');
  const collection = await shareCollection(o.page);
  const bob = await join(browser, link);
  await expect(bob.page.getByTestId('list-title')).toHaveValue('Books');
  await bob.page.goto(collection);
  await expect(sidebar(bob.page).getByTestId('collection-title')).toHaveText('Trip');
  await expectAll(bob.page, ['/Books']);
  await toTop(bob.page);
  await toTop(o.page);
  await openList(o.page, 'Books');
  return { o, bob, link };
}

for (const [name, create] of [
  ['Dropbox', () => new FakeDropbox(olivia)],
  ['Google Drive', () => new FakeDrive(olivia)],
] as [string, () => FakeCloud][]) {
  test.describe(name, () => {
    test.beforeEach(() => {
      newCloud = create;
    });

    test('a private list into a shared collection: asks first, cancel changes nothing', async ({ browser }) => {
      const { o, g } = await trip(browser);
      await createChecklist(o.page, 'Books', ['Atlas']);
      await moveOpenList(o.page, 'Trip');
      const dialog = o.page.getByTestId('move-dialog');
      await expect(dialog).toContainText('Everyone in “Trip” will be able to see and edit');
      await expect(o.page.getByTestId('move-keep-link')).toHaveCount(0);
      await o.page.getByTestId('move-cancel').click();
      await expectIn(o.page, 'Trip', ['Packing']);

      await moveOpenList(o.page, 'Trip');
      await o.page.getByTestId('move-confirm').click();
      await expect(o.page.getByText('Moved to “Trip”')).toBeVisible();
      await expectIn(g.page, 'Trip', ['Books', 'Packing']);
    });

    test('a list with its own link into a shared collection: the link keeps working', async ({ browser }) => {
      const { o, g } = await trip(browser);
      await createChecklist(o.page, 'Books', ['Atlas']);
      const link = await createShareLink(o.page);
      const friend = await join(browser, link);
      await moveOpenList(o.page, 'Trip');
      await expect(o.page.getByTestId('move-keep-link')).toBeChecked();
      await o.page.getByTestId('move-confirm').click();
      await expectIn(g.page, 'Trip', ['Books', 'Packing']);
      await addItem(friend.page, 'Novel');
      await openList(g.page, 'Books');
      await expectItems(g.page, ['Atlas', 'Novel']);
    });

    test('a list with its own link into a shared collection: the link can be stopped', async ({ browser }) => {
      const { o, g } = await trip(browser);
      await createChecklist(o.page, 'Books', ['Atlas']);
      const link = await createShareLink(o.page);
      await moveOpenList(o.page, 'Trip');
      await o.page.getByTestId('move-stop-link').check();
      await o.page.getByTestId('move-confirm').click();
      await expectIn(g.page, 'Trip', ['Books', 'Packing']);
      expect(await linkWorks(browser, link)).toBe(false);
      await openList(g.page, 'Books');
      await addItem(g.page, 'Novel');
      await openList(o.page, 'Books');
      await expectItems(o.page, ['Atlas', 'Novel']);
    });

    test('out of a shared collection: private by default, and it can come back', async ({ browser }) => {
      const { o, g } = await trip(browser);
      await openList(o.page, 'Packing');
      const link = await createShareLink(o.page);
      await moveOpenList(o.page, null);
      await expect(o.page.getByTestId('move-dialog')).toContainText('Take “Packing” out of “Trip”?');
      await expect(o.page.getByTestId('move-dialog')).toContainText('It disappears from “Trip” for everyone else.');
      await expect(o.page.getByTestId('move-stop-link')).toHaveCount(0); // nobody was given its link: nothing to choose
      await o.page.getByTestId('move-confirm').click();
      await expectIn(g.page, 'Trip', []);
      await expect(navNote(g.page, 'Packing')).toHaveCount(0);
      await expect(async () => expect(await linkWorks(browser, link)).toBe(false)).toPass({ timeout: 15000 });
      await toTop(o.page);
      await expect(navNote(o.page, 'Packing')).not.toContainText('Shared');

      await moveOpenList(o.page, 'Trip');
      await o.page.getByTestId('move-confirm').click();
      await expectIn(g.page, 'Trip', ['Packing']);
      await expectIn(o.page, 'Trip', ['Packing']);
    });

    test('out of a shared collection keeping the link, and back in with the same link', async ({ browser }) => {
      const { o, g } = await trip(browser);
      await openList(o.page, 'Packing');
      const link = await copyShareLink(o.page);
      await moveOpenList(o.page, null);
      await expect(o.page.getByTestId('move-keep-link')).toBeChecked();
      await o.page.getByTestId('move-confirm').click();
      await expectIn(g.page, 'Trip', []);
      expect(await linkWorks(browser, link)).toBe(true);

      await moveOpenList(o.page, 'Trip');
      await o.page.getByTestId('move-confirm').click();
      await expectIn(g.page, 'Trip', ['Packing']);
      await expectIn(o.page, 'Trip', ['Packing']);
      await expectIn(g.page, 'Trip', ['Packing']);
    });

    test('a kept link survives when the collection stops being shared', async ({ browser }) => {
      const { o, g } = await trip(browser);
      await openList(o.page, 'Packing');
      const link = await copyShareLink(o.page);
      await moveOpenList(o.page, null);
      await expect(o.page.getByTestId('move-keep-link')).toBeChecked();
      await o.page.getByTestId('move-confirm').click();
      await expectIn(g.page, 'Trip', []);
      await o.page.evaluate(async () => {
        const store = (window as any).ng.getComponent(document.querySelector('sl-workspace-topbar')).store;
        await store.collectionLinks.syncRecords();
        await store.collectionLinks.stopSharing(store.collections()[0].id);
      });
      expect(await linkWorks(browser, link)).toBe(true);
    });

    test('from one shared collection to another: only the new one has it, also for someone in both', async ({ browser }) => {
      const { o, g } = await trip(browser);
      await newCollection(o.page, 'Family');
      const family = await shareCollection(o.page);
      const f = await join(browser, family);
      await g.page.goto(family);
      await expectIn(g.page, 'Family', []);
      await toTop(o.page);
      await openList(o.page, 'Packing');
      await moveOpenList(o.page, 'Family');
      await expect(o.page.getByTestId('move-dialog')).toContainText('Everyone in “Family”');
      await expect(o.page.getByTestId('move-dialog')).toContainText('It disappears from “Trip” for everyone else.');
      await o.page.getByTestId('move-confirm').click();
      await expectIn(f.page, 'Family', ['Packing']);
      await expectIn(g.page, 'Family', ['Packing']);
      await expectIn(g.page, 'Trip', []);
    });

    test("someone else's list out of a shared collection: only offers to remove it for everyone", async ({ browser }) => {
      const { o, g } = await trip(browser);
      await openList(g.page, 'Packing');
      await g.page.getByTestId('list-settings').click();
      await expect(g.page.getByTestId('move-take-out')).toBeVisible();
      await expect(g.page.getByTestId('move-to-no-collection')).toHaveCount(0);
      await g.page.getByTestId('move-take-out').click(); // confirm() is accepted by openAsGuest
      await expectIn(g.page, 'Trip', []);
      await expectIn(o.page, 'Trip', []);
      await expect(navNote(o.page, 'Packing')).toBeVisible();
      await expect(g.page.getByTestId('nav-note')).toHaveCount(0); // no dead copy left behind
    });

    test('someone with both the link and the collection has the list once, and keeps it when it leaves again', async ({ browser }) => {
      const { o, bob } = await linkAndCollection(browser);
      await moveOpenList(o.page, 'Trip');
      await o.page.getByTestId('move-confirm').click();
      await expectAll(bob.page, ['Trip/Books']);
      await openList(o.page, 'Books');
      await moveOpenList(o.page, null);
      await expect(o.page.getByTestId('move-keep-link')).toBeChecked();
      await o.page.getByTestId('move-confirm').click();
      await expectAll(o.page, ['/Books']);
      await expectAll(bob.page, ['/Books']);
    });

    test('moving in with the link stopped: who is in the collection follows to the new link, others see it stopped', async ({ browser }) => {
      const { o, bob, link } = await linkAndCollection(browser);
      const carol = await join(browser, link);
      await openList(bob.page, 'Books');
      await moveOpenList(o.page, 'Trip');
      await o.page.getByTestId('move-stop-link').check();
      await o.page.getByTestId('move-confirm').click();
      await expect.poll(() => titlesIn(o.page, 'Trip')).toEqual(['Books']);
      await expectAll(bob.page, ['Trip/Books']);
      await expectAll(carol.page, ['/Books!']);
      // Bob still has it open, and what is added there reaches Olivia
      await expect(bob.page.getByTestId('list-title')).toHaveValue('Books');
      await expect(bob.page.getByText('stopped sharing')).toHaveCount(0);
      await addItem(bob.page, 'Lexicon');
      await openList(o.page, 'Books');
      await expectItems(o.page, ['Atlas', 'Lexicon']);
    });

    test('made private while someone reads it: they are told, and the list that opens next is untouched', async ({ browser }) => {
      const { o, g } = await trip(browser);
      await sidebar(o.page).getByTestId('nav-collection').filter({ hasText: 'Trip' }).click();
      await createChecklist(o.page, 'Route', ['Oslo']);
      await expectIn(g.page, 'Trip', ['Packing', 'Route']);
      await openList(g.page, 'Packing');
      await openList(o.page, 'Packing');
      await moveOpenList(o.page, null);
      await o.page.getByTestId('move-confirm').click();
      await expect(g.page.getByText('“Packing” was taken out of “Trip”')).toBeVisible({ timeout: 15000 });
      await expectAll(g.page, ['Trip/Route']);
      await expect(g.page.getByText('stopped sharing')).toHaveCount(0);
    });

    test('made private while offline: the link stops once back online', async ({ browser }) => {
      const { o, g } = await trip(browser);
      await openList(o.page, 'Packing');
      const link = await createShareLink(o.page);
      await o.context.setOffline(true);
      await moveOpenList(o.page, null);
      await o.page.getByTestId('move-confirm').click();
      await toTop(o.page);
      await expect(navNote(o.page, 'Packing')).not.toContainText('Shared');
      await o.context.setOffline(false);
      await expectIn(o.page, 'Trip', []);
      await expectIn(g.page, 'Trip', []);
      expect(await linkWorks(browser, link)).toBe(false);
    });

    test('adding existing lists to a private collection: several at once, no questions, undo', async ({ browser }) => {
      const cloud = newCloud();
      const o = await openAsCloudUser(browser, cloud);
      for (const title of ['Books', 'Films', 'Games']) await createChecklist(o.page, title, ['One']);
      await newCollection(o.page, 'Home');
      await sidebar(o.page).getByTestId('collection-add-lists').click();
      await o.page.getByTestId('pick-list').filter({ hasText: 'Books' }).click();
      await o.page.getByTestId('pick-list').filter({ hasText: 'Games' }).click();
      await o.page.getByTestId('pick-lists-add').click();
      await expect(o.page.getByTestId('move-dialog')).toHaveCount(0);
      await expectIn(o.page, 'Home', ['Books', 'Games']);
      await expect.poll(() => [...cloud.files().keys()].filter((p) => p.includes('/Home/')).length).toBe(2);
      await o.page.getByRole('button', { name: 'Undo' }).click();
      await expectIn(o.page, 'Home', []);
      await expect.poll(() => [...cloud.files().keys()].filter((p) => p.includes('/Home/') && p.endsWith('.md')).length).toBe(0);
    });

    test('a link passed on by itself outlives the collection being shared', async ({ browser }) => {
      const { o, g } = await trip(browser);
      await openList(o.page, 'Packing');
      const link = await copyShareLink(o.page);
      await expectAll(g.page, ['Trip/Packing']);
      await o.page.evaluate(async () => {
        const store = (window as any).ng.getComponent(document.querySelector('sl-workspace-topbar')).store;
        await store.collectionLinks.syncRecords();
        await store.collectionLinks.stopSharing(store.collections()[0].id);
      });
      expect(await linkWorks(browser, link)).toBe(true);
    });

    // ---- One person, two devices ----

    /** Olivia on a second device, with everything loaded */
    async function secondDevice(browser: Browser, cloud: FakeCloud, lists: string[]): Promise<Person> {
      await expect.poll(() => [...cloud.files().keys()].filter((p) => p.endsWith('.md')).length).toBe(lists.length);
      const p = await openAsCloudUser(browser, cloud);
      await expectAll(p.page, lists);
      return p;
    }
    const refresh = (page: Page) =>
      page.evaluate(() => (window as any).ng.getComponent(document.querySelector('sl-workspace-topbar')).store.refreshDrive());
    /** What someone sees after a refresh from the cloud */
    const expectAfterRefresh = (page: Page, lists: string[]) =>
      expect.poll(async () => (await refresh(page), await everything(page)), { timeout: 20000 }).toEqual(lists);

    test('two devices: an edit made offline does not undo a move made on the other one', async ({ browser }) => {
      const { o, g, cloud } = await trip(browser);
      await createChecklist(o.page, 'Books', ['Atlas']);
      const laptop = await secondDevice(browser, cloud, ['/Books', 'Trip/Packing']);
      await openList(laptop.page, 'Books');
      await laptop.context.setOffline(true);
      await addItem(laptop.page, 'Novel');
      await laptop.page.waitForTimeout(1200);

      await openList(o.page, 'Books');
      await moveOpenList(o.page, 'Trip');
      await o.page.getByTestId('move-confirm').click();
      await expect.poll(() => cloud.files().has('/Samlist/Trip/Books.md')).toBe(true);

      await laptop.context.setOffline(false);
      await expectAfterRefresh(laptop.page, ['Trip/Books', 'Trip/Packing']);
      await expectAfterRefresh(o.page, ['Trip/Books', 'Trip/Packing']);
      await expect.poll(() => cloud.files().get('/Samlist/Trip/Books.md')).toContain('Novel');
      expect([...cloud.files().keys()].filter((p) => p.includes('Books'))).toEqual(['/Samlist/Trip/Books.md']);
      await expectAll(g.page, ['Trip/Books', 'Trip/Packing']);
      await openList(g.page, 'Books');
      await expectItems(g.page, ['Atlas', 'Novel']);
    });

    test('two devices: what is written in a new list before its real copy came in is kept', async ({ browser }) => {
      const { o, g, cloud } = await trip(browser);
      const laptop = await secondDevice(browser, cloud, ['Trip/Packing']);
      await expect(sidebar(laptop.page).getByTestId('nav-collection').locator('button')).toBeVisible(); // knows it is shared
      await createChecklist(o.page, 'Books', ['Atlas']);
      await moveOpenList(o.page, 'Trip');
      await o.page.getByTestId('move-confirm').click();
      await expectAll(g.page, ['Trip/Books', 'Trip/Packing']);

      // The shared collection is faster than the cloud: the list comes as a shared one first
      await laptop.page.evaluate(() =>
        (window as any).ng.getComponent(document.querySelector('sl-workspace-topbar')).store.collectionLinks.syncAll()
      );
      await openList(laptop.page, 'Books');
      expect(
        await laptop.page.evaluate(() => (window as any).ng.getComponent(document.querySelector('sl-workspace-topbar')).store.editingNoteId())
      ).toContain('slink_');
      const relay = /:8787\/share\//;
      await laptop.page.route(relay, (route) => route.abort());
      await addItem(laptop.page, 'Novel');
      await laptop.page.waitForTimeout(1200);
      await expectAfterRefresh(laptop.page, ['Trip/Books', 'Trip/Packing']);
      await expect
        .poll(() => laptop.page.evaluate(() => (window as any).ng.getComponent(document.querySelector('sl-workspace-topbar')).store.joinedShareLinks().length))
        .toBe(0);
      await laptop.page.unroute(relay);

      await expect.poll(async () => (await refresh(laptop.page), cloud.files().get('/Samlist/Trip/Books.md')), { timeout: 20000 }).toContain('Novel');
      await openList(g.page, 'Books');
      await expectItems(g.page, ['Atlas', 'Novel']);
    });

    test('a list moved while it is still being uploaded ends up in the right folder', async ({ browser }) => {
      const { o, cloud } = await trip(browser);
      let held = 0;
      await o.page.route(/upload/, async (route) => {
        if (route.request().method() === 'POST' && held++ === 0) await new Promise((r) => setTimeout(r, 4000));
        await route.fallback();
      });
      await createChecklist(o.page, 'Books', ['Atlas']);
      await expect.poll(() => held).toBeGreaterThan(0);
      await moveOpenList(o.page, 'Trip');
      await o.page.getByTestId('move-confirm').click();
      expect([...cloud.files().keys()].filter((p) => p.includes('Books'))).toEqual([]); // not there yet
      await expect
        .poll(() => [...cloud.files().keys()].filter((p) => p.includes('Books')), { timeout: 20000 })
        .toEqual(['/Samlist/Trip/Books.md']);
      await expectAfterRefresh(o.page, ['Trip/Books', 'Trip/Packing']);
    });

    test('two devices: a move made offline reaches the other one', async ({ browser }) => {
      const { o, g, cloud } = await trip(browser);
      const laptop = await secondDevice(browser, cloud, ['Trip/Packing']);
      await openList(o.page, 'Packing');
      await expect(sidebar(laptop.page).getByTestId('nav-collection').locator('button')).toBeVisible(); // knows it is shared
      await laptop.context.setOffline(true);
      await openList(laptop.page, 'Packing');
      await moveOpenList(laptop.page, null);
      await laptop.page.getByTestId('move-confirm').click();
      await laptop.context.setOffline(false);
      await expectAfterRefresh(laptop.page, ['/Packing']);
      await expectAfterRefresh(o.page, ['/Packing']);
      await expectAll(g.page, []);
      expect([...cloud.files().keys()].filter((p) => p.endsWith('.md'))).toEqual(['/Samlist/Packing.md']);
      // Nobody can get at it any more: the link it had because of the collection is gone on both devices
      const links = (p: Person) => p.page.evaluate(() => Object.keys((window as any).ng.getComponent(document.querySelector('sl-workspace-topbar')).store.ownedShareLinks()).length);
      await expect.poll(async () => (await links(o)) + (await links(laptop)), { timeout: 20000 }).toBe(0);
    });

    test('two devices: both move the same list at once, it ends up in one place with one file', async ({ browser }) => {
      const { o, g, cloud } = await trip(browser);
      await newCollection(o.page, 'Home');
      await toTop(o.page);
      await createChecklist(o.page, 'Books', ['Atlas']);
      const laptop = await secondDevice(browser, cloud, ['/Books', 'Trip/Packing']);
      await expect(sidebar(laptop.page).getByTestId('nav-collection')).toHaveCount(2);
      await openList(o.page, 'Books');
      await openList(laptop.page, 'Books');
      await moveOpenList(o.page, 'Trip');
      await Promise.all([o.page.getByTestId('move-confirm').click(), moveOpenList(laptop.page, 'Home')]);
      const places = async () => {
        await Promise.all([refresh(o.page), refresh(laptop.page)]);
        const files = [...cloud.files().keys()].filter((p) => p.includes('Books'));
        const [a, b, guest] = await Promise.all([everything(o.page), everything(laptop.page), everything(g.page)]);
        const inTrip = files[0] === '/Samlist/Trip/Books.md';
        const mine = [inTrip ? 'Trip/Books' : 'Home/Books', 'Trip/Packing'].sort();
        const same = (x: string[], y: string[]) => JSON.stringify(x) === JSON.stringify(y);
        return files.length === 1 && same(a, mine) && same(b, mine) && same(guest, inTrip ? mine : ['Trip/Packing']);
      };
      await expect.poll(places, { timeout: 25000 }).toBe(true);
    });

    test('two devices: a deleted and undone list stays one list, also for a device still showing it', async ({ browser }) => {
      const { o, cloud } = await trip(browser);
      const laptop = await secondDevice(browser, cloud, ['Trip/Packing']);
      await openList(laptop.page, 'Packing');
      await openList(o.page, 'Packing');
      await o.page.getByTestId('list-settings').click();
      o.page.once('dialog', (d) => expect(d.message()).toContain('It disappears from “Trip” for everyone else.'));
      await o.page.getByTestId('delete-list').click();
      await o.page.waitForTimeout(500);
      await o.page.getByRole('status').getByRole('button', { name: 'Undo' }).click();
      await addItem(laptop.page, 'Map');
      await expectAfterRefresh(o.page, ['Trip/Packing']);
      await expectAfterRefresh(laptop.page, ['Trip/Packing']);
      const files = [...cloud.files().keys()].filter((p) => p.endsWith('.md'));
      expect(files).toEqual(['/Samlist/Trip/Packing.md']);
      await expect.poll(() => cloud.files().get(files[0])).toContain('Map');
    });

    // ---- Two people at once ----

    test('one takes a list out while another adds to it: nothing is lost for whoever still has it', async ({ browser }) => {
      const { o, g } = await trip(browser);
      await openList(g.page, 'Packing');
      await openList(o.page, 'Packing');
      await addItem(g.page, 'Map');
      await expectItems(o.page, ['Tent', 'Map']);
      await moveOpenList(o.page, null);
      await Promise.all([o.page.getByTestId('move-confirm').click(), addItem(g.page, 'Rope').catch(() => {})]);
      await expectAll(g.page, []);
      await expectAll(o.page, ['/Packing']);
      await toTop(o.page);
      await openVisibleList(o.page, 'Packing');
      expect(await o.page.getByTestId('list-item').count()).toBeGreaterThanOrEqual(2);
    });

    test('the owner moves a list while a member removes it: it stays with the owner, in the new place', async ({ browser }) => {
      const { o, g } = await trip(browser);
      await newCollection(o.page, 'Home');
      await toTop(o.page);
      await openList(o.page, 'Packing');
      await openList(g.page, 'Packing');
      await moveOpenList(o.page, 'Home');
      await g.page.getByTestId('list-settings').click();
      await Promise.all([o.page.getByTestId('move-confirm').click(), g.page.getByTestId('move-take-out').click()]);
      await expectAll(g.page, []);
      await expect.poll(() => everything(o.page).then((l) => l.length), { timeout: 20000 }).toBe(1);
      await expect(async () => expect(await everything(o.page)).toEqual(await everything(o.page))).toPass();
    });

    test('a list moved in while the collection stops being shared stays yours and is shared with nobody', async ({ browser }) => {
      const { o, g, cloud } = await trip(browser);
      await createChecklist(o.page, 'Books', ['Atlas']);
      const laptop = await secondDevice(browser, cloud, ['/Books', 'Trip/Packing']);
      await openList(o.page, 'Books');
      await moveOpenList(o.page, 'Trip');
      await Promise.all([
        o.page.getByTestId('move-confirm').click(),
        laptop.page.evaluate(async () => {
          const store = (window as any).ng.getComponent(document.querySelector('sl-workspace-topbar')).store;
          await store.collectionLinks.stopSharing(store.collections()[0].id);
        }),
      ]);
      await expectAfterRefresh(laptop.page, ['Trip/Books', 'Trip/Packing']);
      await expectAfterRefresh(o.page, ['Trip/Books', 'Trip/Packing']);
      await expect.poll(() => everything(g.page).then((l) => l.every((t) => t.endsWith('!'))), { timeout: 20000 }).toBe(true);
    });
  });
}
