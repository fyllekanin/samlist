import { expect, type Page } from '@playwright/test';
import { test } from './fixtures';
import { FakeDrive } from './fakes/fake-drive';
import { FakeDropbox } from './fakes/fake-dropbox';
import {
  addItem, createChecklist, createCollection, createList, expectItems, inApp, openAsCloudUser, openAsGuest, openList, shareCollection, type Person,
} from './support';

const ownerCloud = () => new FakeDropbox({ displayName: 'Olivia Owner', email: 'olivia@example.test' });

const sidebar = (page: Page) => page.locator('aside');
const navNote = (page: Page, title: string) => page.getByTestId('nav-note').filter({ hasText: title });
const navCollection = (page: Page, title: string) => page.getByTestId('nav-collection').filter({ hasText: title });

/** The owner with a shared collection "Trip" holding "Packing" and "Route"; a guest (no cloud) who opened its link. */
async function sharedTrip(browser: import('@playwright/test').Browser): Promise<{ o: Person; g: Person; url: string }> {
  const o = await openAsCloudUser(browser, ownerCloud());
  await createCollection(o.page, 'Trip');
  await createChecklist(o.page, 'Packing', ['Tent']);
  await createChecklist(o.page, 'Route', ['Oslo']);
  const url = await shareCollection(o.page);

  const g = await openAsGuest(browser);
  await g.page.goto(url);
  await expect(g.page.getByText('You joined “Trip”')).toBeVisible();
  await expect(sidebar(g.page).getByTestId('collection-title')).toHaveText('Trip');
  await expect(navNote(g.page, 'Packing')).toBeVisible();
  await expect(navNote(g.page, 'Route')).toBeVisible();
  return { o, g, url };
}

/** Shows the collection's lists in the sidebar, from the top level or from inside it (a reload may land in either). */
async function openCollection(page: Page, title: string): Promise<void> {
  const header = sidebar(page).getByTestId('collection-title');
  // A reload may still be putting you back inside the collection: give it a moment first
  const inside = await expect(header).toHaveText(title, { timeout: 1500 }).then(() => true, () => false);
  if (inside) return;
  await navCollection(page, title).click({ timeout: 3000 });
  await expect(header).toHaveText(title);
}

/** Picks up the other person's changes now instead of waiting for the 30 s refresh. */
async function syncNow(page: Page): Promise<void> {
  await page.reload();
  await expect(page.getByTestId('new-list')).toBeVisible();
}

test('opening a collection link brings every list in it, and edits flow both ways', async ({ browser }) => {
  const { o, g, url } = await sharedTrip(browser);

  // The guest can pass the link on, but not stop it
  await sidebar(g.page).getByTestId('collection-share').click();
  await expect(g.page.getByTestId('share-link-url')).toHaveValue(url);
  await expect(g.page.getByTestId('share-link-revoke')).toBeHidden();
  await expect(g.page.getByTestId('share-leave')).toBeVisible();
  await g.page.keyboard.press('Escape');

  await openList(g.page, 'Packing');
  await addItem(g.page, 'Stove');
  await sidebar(o.page).getByTestId('nav-note').filter({ hasText: 'Packing' }).click();
  await expectItems(o.page, ['Tent', 'Stove']);
});

test('lists added later by either person show up for the other, inside the collection', async ({ browser }) => {
  const { o, g } = await sharedTrip(browser);

  // The guest adds a list (they have no cloud: it lives in their browser and is shared through the collection)
  await createChecklist(g.page, 'Snacks', ['Chips']);
  // The owner adds one too
  await createChecklist(o.page, 'Tickets', ['Train']);

  await expect(async () => {
    await syncNow(o.page);
    await openCollection(o.page, 'Trip');
    await expect(navNote(o.page, 'Snacks')).toBeVisible({ timeout: 2000 });
  }).toPass({ timeout: 20000 });
  await navNote(o.page, 'Snacks').click();
  await expectItems(o.page, ['Chips']);

  await expect(async () => {
    await syncNow(g.page);
    await openCollection(g.page, 'Trip');
    await expect(navNote(g.page, 'Tickets')).toBeVisible({ timeout: 2000 });
  }).toPass({ timeout: 20000 });
});

test('removing a list from the shared collection takes it out for everyone; it stays with its maker', async ({ browser }) => {
  const { o, g } = await sharedTrip(browser);

  await navNote(g.page, 'Route').click();
  await g.page.getByTestId('leave-list').click(); // "Remove" (confirmed)
  await expect(navNote(g.page, 'Route')).toBeHidden();

  await expect(async () => {
    await syncNow(o.page);
    await openCollection(o.page, 'Trip');
    await expect(navNote(o.page, 'Packing')).toBeVisible({ timeout: 2000 });
    await expect(navNote(o.page, 'Route')).toBeHidden({ timeout: 2000 });
  }).toPass({ timeout: 20000 });
  // Still the owner's list, now outside the collection
  await sidebar(o.page).getByTestId('collection-back').click();
  await expect(navNote(o.page, 'Route')).toBeVisible();
});

test('deleting your own list in the shared collection removes it for everyone once the undo window is over', async ({ browser }) => {
  const { o, g } = await sharedTrip(browser);
  await createChecklist(g.page, 'Snacks', ['Chips']);
  await expect(async () => {
    await syncNow(o.page);
    await openCollection(o.page, 'Trip');
    await expect(navNote(o.page, 'Snacks')).toBeVisible({ timeout: 2000 });
  }).toPass({ timeout: 20000 });

  // The guest deletes the list they made; then the owner deletes one of theirs
  await navNote(g.page, 'Snacks').click();
  await g.page.getByTestId('list-settings').click();
  await g.page.getByTestId('delete-list').click();
  await expect(navNote(g.page, 'Snacks')).toBeHidden();
  await navNote(o.page, 'Route').click();
  o.page.once('dialog', (d) => expect(d.message()).toContain('It disappears from “Trip” for everyone else.'));
  await o.page.getByTestId('list-settings').click();
  await o.page.getByTestId('delete-list').click();
  await expect(navNote(o.page, 'Route')).toBeHidden();

  await expect(async () => {
    await syncNow(o.page);
    await openCollection(o.page, 'Trip');
    await expect(navNote(o.page, 'Packing')).toBeVisible({ timeout: 2000 });
    await expect(navNote(o.page, 'Snacks')).toBeHidden({ timeout: 2000 });
  }).toPass({ timeout: 40000 });
  await expect(async () => {
    await syncNow(g.page);
    await openCollection(g.page, 'Trip');
    await expect(navNote(g.page, 'Packing')).toBeVisible({ timeout: 2000 });
    await expect(navNote(g.page, 'Route')).toBeHidden({ timeout: 2000 });
  }).toPass({ timeout: 40000 });
});

test('when the owner stops sharing, the guest is told and keeps read-only copies plus their own lists', async ({ browser }) => {
  const { o, g } = await sharedTrip(browser);
  await createChecklist(g.page, 'Snacks', ['Chips']);
  await expect(async () => {
    await syncNow(o.page);
    await openCollection(o.page, 'Trip');
    await expect(navNote(o.page, 'Snacks')).toBeVisible({ timeout: 2000 });
  }).toPass({ timeout: 20000 });

  await sidebar(o.page).getByTestId('collection-share').click();
  await o.page.getByTestId('share-link-revoke').click();
  await expect(o.page.getByTestId('share-link-create')).toBeVisible();
  await o.page.keyboard.press('Escape');

  await expect(async () => {
    await syncNow(g.page);
    await openCollection(g.page, 'Trip');
    await expect(sidebar(g.page).getByTestId('collection-link-stopped')).toBeVisible({ timeout: 2000 });
  }).toPass({ timeout: 20000 });
  await expect(sidebar(g.page).getByTestId('collection-link-stopped')).toContainText('Olivia Owner stopped sharing');
  // The owner's list is a read-only copy now; the guest's own list is still theirs to edit
  await navNote(g.page, 'Packing').click();
  await expect(g.page.getByTestId('add-item-input')).toBeHidden();
  await navNote(g.page, 'Snacks').click();
  await addItem(g.page, 'Nuts');

  // Clearing it removes the copies, the guest's own list stays
  await sidebar(g.page).getByTestId('collection-stopped-remove').click();
  await expect(navNote(g.page, 'Packing')).toBeHidden();
  await expect(navNote(g.page, 'Snacks')).toBeVisible();
});

test('a guest leaving keeps their own lists and the owner keeps theirs; the guest\'s lists leave the collection', async ({ browser }) => {
  const { o, g } = await sharedTrip(browser);
  await createChecklist(g.page, 'Snacks', ['Chips']);
  await expect(async () => {
    await syncNow(o.page);
    await openCollection(o.page, 'Trip');
    await expect(navNote(o.page, 'Snacks')).toBeVisible({ timeout: 2000 });
  }).toPass({ timeout: 20000 });

  await sidebar(g.page).getByTestId('collection-leave').click();
  await expect(navNote(g.page, 'Packing')).toBeHidden();
  await expect(navNote(g.page, 'Snacks')).toBeVisible();

  // The guest's list went with them: no read-only leftover for the owner
  await expect(async () => {
    await syncNow(o.page);
    await openCollection(o.page, 'Trip');
    await expect(navNote(o.page, 'Packing')).toBeVisible({ timeout: 2000 });
    await expect(navNote(o.page, 'Route')).toBeVisible({ timeout: 2000 });
    await expect(navNote(o.page, 'Snacks')).toBeHidden({ timeout: 2000 });
  }).toPass({ timeout: 20000 });
});

test('opening the link again after leaving brings every list back', async ({ browser }) => {
  const { g, url } = await sharedTrip(browser);
  await sidebar(g.page).getByTestId('collection-leave').click();
  await expect(navNote(g.page, 'Packing')).toBeHidden();

  await g.page.goto(url);
  await openCollection(g.page, 'Trip');
  await expect(navNote(g.page, 'Packing')).toBeVisible();
  await expect(navNote(g.page, 'Route')).toBeVisible();
});

test('opening your own collection link opens your collection', async ({ browser }) => {
  const { o, url } = await sharedTrip(browser);
  await sidebar(o.page).getByTestId('collection-back').click();
  await o.page.goto(url);
  await expect(sidebar(o.page).getByTestId('collection-title')).toHaveText('Trip');
  await expect(navNote(o.page, 'Packing')).toBeVisible();
  await expect(o.page.getByTestId('nav-collection')).toHaveCount(0);
});

test('a guest with their own cloud keeps the collection there, and it survives a reload on both sides', async ({ browser }) => {
  const o = await openAsCloudUser(browser, ownerCloud());
  await createCollection(o.page, 'Trip');
  await createChecklist(o.page, 'Packing', ['Tent']);
  const url = await shareCollection(o.page);

  const guestCloud = new FakeDropbox({ displayName: 'Gus Guest', email: 'gus@example.test' });
  const g = await openAsCloudUser(browser, guestCloud);
  await g.page.goto(url);
  await expect(navNote(g.page, 'Packing')).toBeVisible();
  await createChecklist(g.page, 'Snacks', ['Chips']);

  // Reloaded (the collection gets its id from the guest's cloud): everything is still in it
  await expect(async () => {
    await syncNow(g.page);
    await openCollection(g.page, 'Trip');
    await expect(navNote(g.page, 'Packing')).toBeVisible({ timeout: 2000 });
    await expect(navNote(g.page, 'Snacks')).toBeVisible({ timeout: 2000 });
  }).toPass({ timeout: 20000 });
  // The guest's own list is in their cloud
  await expect.poll(() => guestCloud.fileContaining('Chips')).toBeTruthy();

  await expect(async () => {
    await syncNow(o.page);
    await openCollection(o.page, 'Trip');
    await expect(navNote(o.page, 'Snacks')).toBeVisible({ timeout: 2000 });
  }).toPass({ timeout: 20000 });
});

test("the owner's other device knows the collection is shared, and shares lists added there", async ({ browser }) => {
  const cloud = ownerCloud();
  const o = await openAsCloudUser(browser, cloud);
  await createCollection(o.page, 'Trip');
  await createChecklist(o.page, 'Packing', ['Tent']);
  const url = await shareCollection(o.page);
  const g = await openAsGuest(browser);
  await g.page.goto(url);
  await expect(navNote(g.page, 'Packing')).toBeVisible();

  // The first device has written its link records to the cloud
  await expect.poll(() => cloud.fileContaining('createdLists')).toBeTruthy();
  // Second device of the owner (same cloud account)
  const o2 = await openAsCloudUser(browser, cloud);
  await openCollection(o2.page, 'Trip');
  await expect(navNote(o2.page, 'Packing')).toBeVisible();
  await createChecklist(o2.page, 'Tickets', ['Train']);
  await sidebar(o2.page).getByTestId('collection-share').click();
  await expect(o2.page.getByTestId('share-link-url')).toHaveValue(url);
  await o2.page.keyboard.press('Escape');

  await expect(async () => {
    await syncNow(g.page);
    await openCollection(g.page, 'Trip');
    await expect(navNote(g.page, 'Tickets')).toBeVisible({ timeout: 2000 });
  }).toPass({ timeout: 25000 });
});

test('changes a guest makes offline reach everyone once they are back online', async ({ browser }) => {
  const { o, g } = await sharedTrip(browser);
  await g.context.setOffline(true);
  await createChecklist(g.page, 'Snacks', ['Chips']);
  await navNote(g.page, 'Route').click();
  await g.page.getByTestId('leave-list').click();
  await expect(navNote(g.page, 'Route')).toBeHidden();
  await navNote(g.page, 'Packing').click();
  await expect(g.page.getByTestId('list-title')).toHaveValue('Packing');
  await addItem(g.page, 'Stove');

  await g.context.setOffline(false);
  await expect(async () => {
    await syncNow(o.page);
    await openCollection(o.page, 'Trip');
    await expect(navNote(o.page, 'Snacks')).toBeVisible({ timeout: 2000 });
    await expect(navNote(o.page, 'Route')).toBeHidden({ timeout: 2000 });
  }).toPass({ timeout: 30000 });
  await navNote(o.page, 'Packing').click();
  await expectItems(o.page, ['Tent', 'Stove']);
});

test('a guest who was offline when the owner stopped sharing is told once back online', async ({ browser }) => {
  const { o, g } = await sharedTrip(browser);
  await g.context.setOffline(true);
  await sidebar(o.page).getByTestId('collection-share').click();
  await o.page.getByTestId('share-link-revoke').click();
  await expect(o.page.getByTestId('share-link-create')).toBeVisible();
  await o.page.keyboard.press('Escape');

  // Still usable offline, nothing told yet
  await navNote(g.page, 'Packing').click();
  await addItem(g.page, 'Offline idea');
  await g.context.setOffline(false);
  await expect(async () => {
    await syncNow(g.page);
    await openCollection(g.page, 'Trip');
    await expect(sidebar(g.page).getByTestId('collection-link-stopped')).toBeVisible({ timeout: 2000 });
  }).toPass({ timeout: 30000 });
});

test('renaming and recoloring the shared collection reaches the guest', async ({ browser }) => {
  const { o, g } = await sharedTrip(browser);
  await sidebar(o.page).getByTestId('collection-rename').click();
  await o.page.getByTestId('collection-name-input').fill('Road trip');
  await o.page.getByTestId('collection-name-input').press('Enter');
  await expect(sidebar(o.page).getByTestId('collection-title')).toHaveText('Road trip');
  await sidebar(o.page).getByTestId('collection-color-sage').click();

  await expect(async () => {
    await syncNow(g.page);
    await openCollection(g.page, 'Road trip');
    await expect(navNote(g.page, 'Packing')).toBeVisible({ timeout: 2000 });
  }).toPass({ timeout: 30000 });
  const color = await g.page.evaluate(() => {
    const cols = JSON.parse(localStorage.getItem('samlist_web_collections_v1') ?? '[]') as Array<{ title: string; color: string }>;
    return cols.find((c) => c.title === 'Road trip')?.color ?? null;
  });
  expect(color).toBe('sage');
});

test('moving a list into the shared collection shares it; moving one out takes it out for everyone', async ({ browser }) => {
  const { o, g } = await sharedTrip(browser);
  await sidebar(o.page).getByTestId('collection-back').click();
  await createChecklist(o.page, 'Books', ['Atlas']);
  await o.page.getByTestId('list-settings').click();
  await o.page.getByTestId('move-list').click();
  await o.page.getByTestId('move-to-collection').filter({ hasText: 'Trip' }).click();
  await o.page.getByTestId('move-confirm').click();
  await openCollection(o.page, 'Trip');
  await navNote(o.page, 'Packing').click();
  await o.page.getByTestId('list-settings').click();
  await o.page.getByTestId('move-list').click();
  await o.page.getByTestId('move-to-no-collection').click();
  await o.page.getByTestId('move-confirm').click();

  await expect(async () => {
    await syncNow(g.page);
    await openCollection(g.page, 'Trip');
    await expect(navNote(g.page, 'Books')).toBeVisible({ timeout: 2000 });
    await expect(navNote(g.page, 'Packing')).toBeHidden({ timeout: 2000 });
  }).toPass({ timeout: 30000 });
  await navNote(g.page, 'Books').click();
  await expectItems(g.page, ['Atlas']);
});

test('deleting the shared collection stops it for the guest; the lists stay with the owner', async ({ browser }) => {
  const { o, g } = await sharedTrip(browser);
  const question = o.page.waitForEvent('dialog');
  await sidebar(o.page).getByTestId('collection-delete').click();
  expect((await question).message()).toContain('stops being shared'); // answered by acceptDialogs
  await expect(navCollection(o.page, 'Trip')).toBeHidden();
  await expect(navNote(o.page, 'Packing')).toBeVisible();

  await expect(async () => {
    await syncNow(g.page);
    await openCollection(g.page, 'Trip');
    await expect(sidebar(g.page).getByTestId('collection-link-stopped')).toBeVisible({ timeout: 2000 });
  }).toPass({ timeout: 30000 });
});

test('bullet lists and plain text in a shared collection travel too', async ({ browser }) => {
  const { o, g } = await sharedTrip(browser);
  await createList(g.page, 'bullet', 'Ideas');
  await addItem(g.page, 'Museum');
  await createList(g.page, 'text', 'Notes');
  await g.page.locator('textarea.nx-doc-textarea').fill('Check in at 3pm');

  await expect(async () => {
    await syncNow(o.page);
    await openCollection(o.page, 'Trip');
    await expect(navNote(o.page, 'Ideas')).toBeVisible({ timeout: 2000 });
    await expect(navNote(o.page, 'Notes')).toBeVisible({ timeout: 2000 });
  }).toPass({ timeout: 30000 });
  await navNote(o.page, 'Ideas').click();
  await expect(o.page.getByText('Museum')).toBeVisible();
  await navNote(o.page, 'Notes').click();
  await expect(o.page.locator('textarea.nx-doc-textarea')).toHaveValue('Check in at 3pm');
});

test('opening the link of a collection that is still empty shows the collection, and lists added later', async ({ browser }) => {
  const o = await openAsCloudUser(browser, ownerCloud());
  await createCollection(o.page, 'Trip');
  const url = await shareCollection(o.page);

  const g = await openAsGuest(browser);
  await g.page.goto(url);
  await expect(g.page.getByText('You joined “Trip”')).toBeVisible();
  await expect(sidebar(g.page).getByTestId('collection-title')).toHaveText('Trip');

  await createChecklist(o.page, 'Packing', ['Tent']);
  await expect(async () => {
    await syncNow(g.page);
    await openCollection(g.page, 'Trip');
    await expect(navNote(g.page, 'Packing')).toBeVisible({ timeout: 2000 });
  }).toPass({ timeout: 20000 });
});

for (const Cloud of [FakeDrive, FakeDropbox]) {
  for (const how of ['left', 'stopped']) {
    test(`a shared collection that was ${how} doesn't come back from your own cloud (${Cloud.name})`, async ({ browser }) => {
      const o = await openAsCloudUser(browser, ownerCloud());
      await createCollection(o.page, 'Trip');
      await createChecklist(o.page, 'Packing', ['Tent']);
      const url = await shareCollection(o.page);
      const g = await openAsCloudUser(browser, new Cloud({ displayName: 'Gus Guest', email: 'gus@example.test' }));
      await g.page.goto(url);
      await expect(navNote(g.page, 'Packing')).toBeVisible();
      await expect(async () => {
        await syncNow(g.page);
        await openCollection(g.page, 'Trip');
      }).toPass();

      if (how === 'stopped') {
        await sidebar(o.page).getByTestId('collection-delete').click();
        await sidebar(g.page).getByTestId('collection-stopped-remove').click();
      } else await sidebar(g.page).getByTestId('collection-leave').click();
      await expect(navCollection(g.page, 'Trip')).toHaveCount(0);
      for (let i = 0; i < 2; i++) {
        await g.page.waitForTimeout(1500); // what the cloud still has would be back by now
        await expect(navCollection(g.page, 'Trip')).toHaveCount(0);
        await syncNow(g.page);
      }
    });
  }
}

test('a collection two of your devices made a folder for is one collection, and goes as one', async ({ browser }) => {
  const cloud = new FakeDrive({ displayName: 'Olivia Owner', email: 'olivia@example.test' });
  const o = await openAsCloudUser(browser, cloud);
  await createCollection(o.page, 'Trip');
  await createChecklist(o.page, 'Packing', ['Tent']);
  await createChecklist(o.page, 'Route', ['Oslo']);
  await expect.poll(() => cloud.files().size).toBe(2);
  const file = [...cloud.files().keys()].find((f) => f.endsWith('Trip/Route.md'))!;
  cloud.addFolderTwin('Trip', file);
  await syncNow(o.page);
  await o.page.waitForTimeout(1500);
  if (await sidebar(o.page).getByTestId('collection-back').isVisible()) await sidebar(o.page).getByTestId('collection-back').click();
  await expect(navCollection(o.page, 'Trip')).toHaveCount(1);
  await openCollection(o.page, 'Trip');
  await expect(navNote(o.page, 'Packing')).toBeVisible();
  await expect(navNote(o.page, 'Route')).toBeVisible();

  await sidebar(o.page).getByTestId('collection-delete').click();
  await expect.poll(() => cloud.folders('Trip')).toBe(0);
  expect(cloud.files().size).toBe(2);
  await syncNow(o.page);
  await expect(navNote(o.page, 'Packing')).toBeVisible();
  await expect(navNote(o.page, 'Route')).toBeVisible();
  await expect(navCollection(o.page, 'Trip')).toHaveCount(0);
});

const RELAY = /:8787\/share\//;

test('what you just wrote reaches the others when you leave', async ({ browser }) => {
  const { o, g } = await sharedTrip(browser);
  await openList(g.page, 'Packing');
  await g.context.route(RELAY, (r) => (r.request().method() === 'PUT' ? r.abort() : r.continue()));
  await addItem(g.page, 'Rope');
  await g.page.waitForTimeout(500);
  await g.context.unroute(RELAY);
  await inApp(g.page, (store) => store.collectionLinks.leave(store.collections()[0].id));
  await inApp(o.page, (store) => store.links.syncAllShareLinks());
  await openList(o.page, 'Packing');
  await expectItems(o.page, ['Tent', 'Rope']);
});

test('taking a list out keeps what the others just wrote in it', async ({ browser }) => {
  const { o, g } = await sharedTrip(browser);
  await openList(o.page, 'Route');
  await o.context.route(RELAY, (r) => r.abort());
  await openList(g.page, 'Packing');
  await addItem(g.page, 'Rope');
  await g.page.waitForTimeout(1500);
  await o.context.unroute(RELAY);
  await inApp(o.page, (store) => store.moves.move([store.notes().find((n: any) => n.title === 'Packing').id], null, true));
  await expect.poll(() => inApp(o.page, (store) => store.notes().find((n: any) => n.title === 'Packing').rawMarkdown)).toContain('Rope');
});

test('an old name your cloud still had does not replace a newer one', async ({ browser }) => {
  const cloud = ownerCloud();
  const one = await openAsCloudUser(browser, cloud);
  await createCollection(one.page, 'Trip');
  await createChecklist(one.page, 'Packing', ['Tent']);
  await shareCollection(one.page);
  const two = await openAsCloudUser(browser, cloud);
  const rename = (name: string) => inApp(one.page, async (store, name) => (await store.renameCollection(store.collections()[0], name), await store.collectionLinks.syncAll()), name);
  const name = (p: Page) => inApp(p, (store) => store.collections().map((c: any) => c.title).join());
  await expect.poll(() => inApp(two.page, (store) => store.ownedCollectionLinks().length && Object.keys(store.collectionLinks.bases()).length)).toBe(1);
  await two.context.route(RELAY, (r) => r.abort());
  await rename('Holiday');
  await expect.poll(async () => (await inApp(two.page, (store) => store.refreshDrive()), await name(two.page))).toBe('Holiday');
  await rename('Summer');
  await two.context.unroute(RELAY);
  await inApp(two.page, (store) => store.collectionLinks.syncAll());
  await inApp(one.page, (store) => store.collectionLinks.syncAll());
  for (const p of [one.page, two.page]) await expect.poll(() => name(p)).toBe('Summer');
});

test('a new list that gets its cloud id while its link is being made has one link, and is there once', async ({ browser }) => {
  const cloud = ownerCloud();
  const o = await openAsCloudUser(browser, cloud);
  await createCollection(o.page, 'Trip');
  await createChecklist(o.page, 'Packing', ['Tent']);
  await shareCollection(o.page);

  let release = () => {};
  const released = new Promise<void>((r) => (release = r));
  let made = 0;
  await o.context.route(RELAY, async (r) => {
    if (r.request().method() === 'POST') {
      made++;
      await released;
    }
    await r.continue();
  });
  await createChecklist(o.page, 'Snacks', ['Chips']);
  await expect.poll(() => made, { timeout: 20_000 }).toBe(1);
  await inApp(o.page, (store) => store.refreshDrive());
  release();
  const links = () =>
    inApp(o.page, (store) => {
      const snacks = store.notes().filter((n: any) => n.title === 'Snacks');
      return [snacks.length, Boolean(store.ownedShareLinks()[snacks[0].id]), Object.keys(store.ownedShareLinks()).every((id) => store.notes().some((n: any) => n.id === id))].join();
    });
  await expect.poll(links).toBe('1,true,true');
  // Your other device hears of that link instead of making a second one
  const second = await openAsCloudUser(browser, cloud);
  await inApp(second.page, (store) => store.collectionLinks.syncAll());
  await inApp(o.page, (store) => store.collectionLinks.syncAll());
  expect(made).toBe(1);
});

test('a list deleted while its link is being made stays deleted for everyone', async ({ browser }) => {
  const o = await openAsCloudUser(browser, ownerCloud());
  await createCollection(o.page, 'Trip');
  await createChecklist(o.page, 'Packing', ['Tent']);
  const url = await shareCollection(o.page);
  const guest = await openAsGuest(browser);
  await guest.page.goto(url);
  await expect.poll(() => inApp(guest.page, (store) => store.notes().some((n: any) => n.title === 'Packing'))).toBe(true);

  let release = () => {};
  const released = new Promise<void>((r) => (release = r));
  let made = 0;
  await guest.context.route(RELAY, async (r) => {
    if (r.request().method() === 'POST') {
      made++;
      await released;
    }
    await r.continue();
  });
  await inApp(guest.page, (store) => {
    void store.createNote('checklist', store.collections().find((c: any) => store.collectionLinks.linkFor(c)).id);
    store.saveNote(store.links.withContent(store.notes()[0], { title: 'Snacks', rawMarkdown: '<!-- samlist:type=checklist -->\n- [ ] Chips\n' }));
  });
  await expect.poll(() => made, { timeout: 20_000 }).toBe(1);
  await inApp(guest.page, (store) => store.deleteNote(store.notes().find((n: any) => n.title === 'Snacks')));
  release();
  await guest.page.waitForTimeout(1500);
  for (const p of [guest.page, o.page]) await inApp(p, (store) => store.collectionLinks.syncAll());
  await o.page.waitForTimeout(500);
  expect(await inApp(guest.page, (store) => Object.keys(store.ownedShareLinks()).length)).toBe(0);
  expect(await inApp(o.page, (store) => store.notes().some((n: any) => n.title === 'Snacks'))).toBe(false);
});

test('what a guest wrote without a connection survives the list being taken out and put back in meanwhile', async ({ browser }) => {
  const o = await openAsCloudUser(browser, ownerCloud());
  await createCollection(o.page, 'Trip');
  await createChecklist(o.page, 'Packing', ['Tent', 'Stove']);
  const url = await shareCollection(o.page);
  const guest = await openAsGuest(browser);
  await guest.page.goto(url);
  await expect.poll(() => inApp(guest.page, (store) => store.notes().some((n: any) => n.title === 'Packing'))).toBe(true);

  await guest.context.route(RELAY, (r) => r.abort());
  await inApp(guest.page, (store) => {
    const n = store.notes().find((n: any) => n.title === 'Packing');
    store.saveNote(store.links.withContent(n, { title: n.title, rawMarkdown: `${n.rawMarkdown.trimEnd()}\n- [ ] Lamp\n` }));
  });
  for (const inside of [false, true]) {
    await inApp(o.page, async (store, back: boolean) => {
      const trip = store.collections().find((c: any) => store.collectionLinks.linkFor(c));
      await store.moves.move([store.notes().find((n: any) => n.title === 'Packing').id], back ? trip.id : null, true);
      await store.collectionLinks.syncAll();
    }, inside);
  }
  // Removed after that: what the guest had before must not bring it back
  await inApp(o.page, (store) => {
    const n = store.notes().find((n: any) => n.title === 'Packing');
    store.saveNote(store.links.withContent(n, { title: n.title, rawMarkdown: n.rawMarkdown.replace('- [ ] Stove\n', '') }));
  });
  await expect.poll(() => inApp(o.page, (store) => store.unsyncedNoteIds().size), { timeout: 15_000 }).toBe(0);
  await guest.context.unroute(RELAY);

  const items = (p: Page) => inApp(p, (store) => store.notes().filter((n: any) => n.title === 'Packing').map((n: any) => n.parsed.items.map((i: any) => i.text).sort().join()).join(' + '));
  const sync = (p: Page) => inApp(p, async (store) => (await store.collectionLinks.syncAll(), await store.links.syncAllShareLinks()));
  await expect.poll(async () => (await sync(guest.page), await sync(o.page), [await items(guest.page), await items(o.page)]), { timeout: 30_000 }).toEqual(['Lamp,Tent', 'Lamp,Tent']);
});

test('an item added and removed again while the connection fails stays removed', async ({ browser }) => {
  const o = await openAsCloudUser(browser, ownerCloud());
  await createCollection(o.page, 'Trip');
  await createChecklist(o.page, 'Packing', ['Tent']);
  const url = await shareCollection(o.page);
  const guest = await openAsGuest(browser);
  await guest.page.goto(url);
  await expect.poll(() => inApp(guest.page, (store) => store.notes().some((n: any) => n.title === 'Packing'))).toBe(true);
  const change = (items: string[]) =>
    inApp(guest.page, async (store, items: string[]) => {
      const n = store.notes().find((n: any) => n.title === 'Packing');
      store.saveNote(store.links.withContent(n, { title: n.title, rawMarkdown: `<!-- samlist:type=checklist -->\n${items.map((i) => `- [ ] ${i}\n`).join('')}` }));
      await store.links.syncAllShareLinks();
    }, items);
  await change(['Tent', 'Lamp']);
  await guest.context.route(RELAY, (r) => (r.request().method() === 'PUT' ? r.abort() : r.continue()));
  await change(['Tent']);
  await guest.page.waitForTimeout(2500);
  await guest.context.unroute(RELAY);
  await inApp(guest.page, (store) => store.links.syncAllShareLinks());
  await inApp(o.page, (store) => store.links.syncAllShareLinks());
  for (const p of [guest.page, o.page]) {
    await expect.poll(() => inApp(p, (store) => store.notes().find((n: any) => n.title === 'Packing').parsed.items.map((i: any) => i.text).join())).toBe('Tent');
  }
});

test('taken out without a connection, what others write until the link really stops comes along', async ({ browser }) => {
  const o = await openAsCloudUser(browser, ownerCloud());
  await createCollection(o.page, 'Trip');
  await createChecklist(o.page, 'Packing', ['Tent']);
  const url = await shareCollection(o.page);
  const guest = await openAsGuest(browser);
  await guest.page.goto(url);
  await expect.poll(() => inApp(guest.page, (store) => store.notes().some((n: any) => n.title === 'Packing'))).toBe(true);
  await inApp(o.page, (store) => store.links.syncAllShareLinks());
  await o.context.route(RELAY, (r) => r.abort());
  await inApp(o.page, (store) => store.moves.move([store.notes().find((n: any) => n.title === 'Packing').id], null, true));
  await inApp(guest.page, async (store) => {
    const n = store.notes().find((n: any) => n.title === 'Packing');
    store.saveNote(store.links.withContent(n, { title: n.title, rawMarkdown: `${n.rawMarkdown.trimEnd()}\n- [ ] Lamp\n` }));
    await store.links.syncAllShareLinks();
  });
  await o.context.unroute(RELAY);
  await inApp(o.page, (store) => store.links.syncAllShareLinks());
  await inApp(guest.page, (store) => store.collectionLinks.syncAll());
  await expect.poll(() => inApp(o.page, (store) => store.notes().filter((n: any) => n.title === 'Packing').map((n: any) => [n.collectionId, ...n.parsed.items.map((i: any) => i.text)].join()).join(' + '))).toBe(',Tent,Lamp');
  await expect.poll(() => inApp(guest.page, (store) => store.notes().length)).toBe(0);
});

test('a new list moved out and straight back in has a link again at once', async ({ browser }) => {
  const o = await openAsCloudUser(browser, ownerCloud());
  await createCollection(o.page, 'Trip');
  await createChecklist(o.page, 'Packing', ['Tent']);
  const url = await shareCollection(o.page);
  const link = () => inApp(o.page, (store) => store.ownedShareLinks()[store.notes().find((n: any) => n.title === 'Packing').id]?.roomId ?? null);
  await expect.poll(link).not.toBeNull();
  const before = await link();
  // The collection's index doesn't hear of the moves until both are done
  await o.context.route(RELAY, (r) => (r.request().method() === 'PUT' ? r.abort() : r.continue()));
  await inApp(o.page, async (store) => {
    const id = store.notes().find((n: any) => n.title === 'Packing').id;
    const trip = store.collections()[0].id;
    await store.moves.move([id], null, true);
    await store.moves.move([id], trip, true);
  });
  await o.context.unroute(RELAY);
  await inApp(o.page, (store) => store.collectionLinks.syncAll());
  await expect.poll(async () => ![null, before].includes(await link()), { timeout: 20_000 }).toBe(true);
  const guest = await openAsGuest(browser);
  await guest.page.goto(url);
  await expect.poll(() => inApp(guest.page, (store) => store.notes().filter((n: any) => n.title === 'Packing').length)).toBe(1);
});

test('one of two links for a list goes, and what was removed through it stays removed', async ({ browser }) => {
  const cloud = ownerCloud();
  const one = await openAsCloudUser(browser, cloud);
  await createChecklist(one.page, 'Packing', ['Tent', 'Stove']);
  await expect.poll(() => [...cloud.files().values()].join()).toContain('Stove');
  const two = await openAsCloudUser(browser, cloud);
  await expect.poll(() => inApp(two.page, (store) => store.notes().some((n: any) => n.title === 'Packing'))).toBe(true);
  const gone = await inApp(one.page, async (store) => {
    const here = () => store.notes().find((n: any) => n.title === 'Packing');
    await store.links.createOrGetShareLink(here().id);
    store.saveNote({ ...here(), rawMarkdown: here().rawMarkdown.replace(/\n- \[ \] Stove/, '') });
    await store.links.syncShareNote(here().id);
    const { roomId, key } = store.ownedShareLinks()[here().id];
    return { roomId, key };
  });
  const left = await inApp(
    two.page,
    async (store, link: any) => {
      const id = store.notes().find((n: any) => n.title === 'Packing').id;
      await store.links.rescueFromLink(id, link.roomId, link.key);
      return store.notes().find((n: any) => n.id === id).rawMarkdown;
    },
    gone
  );
  expect(left).toContain('Tent');
  expect(left).not.toContain('Stove');
});

test("your other device, with something unsaved and new to the link, doesn't save over what the cloud has", async ({ browser }) => {
  const cloud = ownerCloud();
  const one = await openAsCloudUser(browser, cloud);
  await createChecklist(one.page, 'Snacks', ['Chips']);
  const inCloud = () => [...cloud.files().values()].join();
  await expect.poll(inCloud).toContain('Chips');
  const two = await openAsCloudUser(browser, cloud);
  const has = (page: Page, item: string) => inApp(page, (store, item) => Boolean(store.notes().find((n: any) => n.title === 'Snacks')?.rawMarkdown.includes(item)), item);
  await expect.poll(() => has(two.page, 'Chips')).toBe(true);
  await inApp(one.page, async (store) => {
    const here = () => store.notes().find((n: any) => n.title === 'Snacks');
    store.saveNote({ ...here(), rawMarkdown: here().rawMarkdown.trimEnd() + '\n- [ ] Nuts\n' });
    await store.links.createOrGetShareLink(here().id);
    await store.links.syncShareLinkRecords();
  });
  await expect.poll(inCloud).toContain('Nuts');
  // What it has is marked as unsaved, but is only an older version
  const kept = await inApp(
    two.page,
    async (store, cloudCopy: any) => {
      const id = store.notes().find((n: any) => n.title === 'Snacks').id;
      await store.links.syncShareLinkRecords();
      store.dirtyNoteIds.add(id);
      const res = await store.links.withCloudCopy(id, { title: 'Snacks', rawMarkdown: cloudCopy });
      return res?.rawMarkdown ?? cloudCopy;
    },
    [...cloud.files().values()].find((f) => String(f).includes('Nuts')) as any
  );
  expect(kept).toContain('Nuts');
});
