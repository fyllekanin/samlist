import { expect, type Page } from '@playwright/test';
import { test } from './fixtures';
import { FakeDrive } from './fakes/fake-drive';
import { FakeDropbox } from './fakes/fake-dropbox';
import { addItem, createChecklist, createList, expectItems, openAsCloudUser, openAsGuest, openList, type Person } from './support';

const ownerCloud = () => new FakeDropbox({ displayName: 'Olivia Owner', email: 'olivia@example.test' });

const sidebar = (page: Page) => page.locator('aside');
const navNote = (page: Page, title: string) => page.getByTestId('nav-note').filter({ hasText: title });
const navCollection = (page: Page, title: string) => page.getByTestId('nav-collection').filter({ hasText: title });

async function createCollection(page: Page, name: string): Promise<void> {
  await page.getByTestId('new-list').click();
  await page.getByTestId('new-collection').click();
  await page.getByTestId('collection-name-input').fill(name);
  await page.getByTestId('collection-name-input').press('Enter');
  await expect(sidebar(page).getByTestId('collection-title')).toHaveText(name);
}

/** Shares the open collection by link and returns the link. */
async function shareCollection(page: Page): Promise<string> {
  await sidebar(page).getByTestId('collection-share').click();
  await expect(page.getByRole('dialog').locator('input[type="email"]')).toHaveCount(0);
  await page.getByTestId('share-link-create').click();
  const urlInput = page.getByTestId('share-link-url');
  await expect(urlInput).toHaveValue(/\/c\/[A-Za-z0-9_-]+#[A-Za-z0-9_-]+$/);
  const url = await urlInput.inputValue();
  await page.keyboard.press('Escape');
  await expect(urlInput).toBeHidden();
  return url;
}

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
