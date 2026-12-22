import { expect, test, type Page } from '@playwright/test';
import { FakeDropbox } from './fakes/fake-dropbox';
import { addItem, createChecklist, createShareLink, expectItems, openAsCloudUser, openAsGuest, openList } from './support';

/** Nothing a user made may disappear, move or come back on its own, whatever the names, the network or the timing. */

const newDropbox = () => new FakeDropbox({ displayName: 'Olivia Owner', email: 'olivia@example.test' });
const navNote = (page: Page, title: string) => page.getByTestId('nav-note').filter({ hasText: title });

async function createCollection(page: Page, title: string): Promise<void> {
  await page.getByTestId('new-list').click();
  await page.getByTestId('new-collection').click();
  await page.getByTestId('collection-name-input').fill(title);
  await page.getByTestId('collection-name-input').press('Enter');
  await expect(page.locator('aside').getByTestId('collection-title')).toHaveText(title);
}

async function deleteOpenList(page: Page): Promise<void> {
  await page.getByTestId('list-settings').click();
  await page.getByTestId('delete-list').click();
}

test('Swedish letters and emoji in list and collection names reach Dropbox and come back', async ({ browser }) => {
  const dropbox = newDropbox();
  const o = await openAsCloudUser(browser, dropbox);
  await createCollection(o.page, 'Fjällresa');
  await createChecklist(o.page, 'Inköpslista 🛒', ['Mjölk']);
  await expect.poll(() => [...dropbox.files().keys()]).toContain('/Samlist/Fjällresa/Inköpslista 🛒.md');

  const other = await openAsCloudUser(browser, dropbox);
  await other.page.getByTestId('nav-collection').filter({ hasText: 'Fjällresa' }).click();
  await openList(other.page, 'Inköpslista 🛒');
  await expectItems(other.page, ['Mjölk']);
});

test('a new list never replaces an existing file with the same name', async ({ browser }) => {
  const dropbox = newDropbox();
  const o = await openAsCloudUser(browser, dropbox);
  await createChecklist(o.page, 'Groceries', ['Milk']);
  await expect.poll(() => dropbox.fileContaining('Milk')).toBeTruthy();

  // Made offline, so it is first uploaded when it already has its name
  dropbox.offline = true;
  await o.context.setOffline(true);
  await createChecklist(o.page, 'Groceries', ['Nails']);
  await o.page.waitForTimeout(1200);
  dropbox.offline = false;
  await o.context.setOffline(false);

  await expect.poll(() => dropbox.fileContaining('Nails')).toBeTruthy();
  expect(dropbox.fileContaining('Milk')).toBeTruthy();
  await o.page.reload();
  await expect(navNote(o.page, 'Groceries')).toHaveCount(2);
});

test('one list that cannot be read does not stop the others, and is not taken for deleted', async ({ browser }) => {
  const dropbox = newDropbox();
  const o = await openAsCloudUser(browser, dropbox);
  await createChecklist(o.page, 'Groceries', ['Milk']);
  const url = await createShareLink(o.page);
  await expect.poll(() => dropbox.fileContaining('Milk')).toBeTruthy();
  await o.page.reload();
  await o.page.waitForTimeout(1500);
  dropbox.failNext('files/download', 503, 1);
  await o.page.reload();
  await o.page.waitForTimeout(3000);
  await expect(navNote(o.page, 'Groceries')).toHaveCount(1);
  const g = await openAsGuest(browser);
  await g.page.goto(url);
  await expectItems(g.page, ['Milk']);
});

test('undoing the delete of a shared list keeps its link working, on every device', async ({ browser }) => {
  const dropbox = newDropbox();
  const o = await openAsCloudUser(browser, dropbox);
  await createChecklist(o.page, 'Groceries', ['Milk']);
  const url = await createShareLink(o.page);
  await expect.poll(() => dropbox.fileContaining('Milk')).toBeTruthy();
  await o.page.waitForTimeout(2500); // link records saved
  const second = await openAsCloudUser(browser, dropbox);
  await expect(navNote(second.page, 'Groceries')).toBeVisible();
  await second.page.waitForTimeout(1500);

  await deleteOpenList(o.page);
  await expect.poll(() => dropbox.fileContaining('Milk')).toBeFalsy();
  await o.page.getByRole('status').getByRole('button', { name: 'Undo' }).click();
  await expect.poll(() => dropbox.fileContaining('Milk')).toBeTruthy();
  await o.page.reload();
  await o.page.waitForTimeout(3000);
  await second.page.reload();
  await second.page.waitForTimeout(3000);

  const g = await openAsGuest(browser);
  await g.page.goto(url);
  await expectItems(g.page, ['Milk']);
  await addItem(g.page, 'Bread');
  await expect.poll(() => dropbox.fileContaining('Bread'), { timeout: 40_000 }).toBeTruthy();
});

test('Dropbox failing to list files leaves the lists and their share links alone', async ({ browser }) => {
  const dropbox = newDropbox();
  const o = await openAsCloudUser(browser, dropbox);
  await createChecklist(o.page, 'Groceries', ['Milk']);
  const url = await createShareLink(o.page);
  await expect.poll(() => dropbox.fileContaining('Milk')).toBeTruthy();
  await o.page.waitForTimeout(2000);

  dropbox.failNext('files/list_folder', 503, 5);
  await o.page.reload();
  await o.page.waitForTimeout(3000);
  await expect(navNote(o.page, 'Groceries')).toHaveCount(1);

  const g = await openAsGuest(browser);
  await g.page.goto(url);
  await expectItems(g.page, ['Milk']);
});

test('a list deleted offline stays deleted', async ({ browser }) => {
  const dropbox = newDropbox();
  const o = await openAsCloudUser(browser, dropbox);
  await createChecklist(o.page, 'Groceries', ['Milk']);
  await expect.poll(() => dropbox.fileContaining('Milk')).toBeTruthy();
  await o.page.reload();
  await openList(o.page, 'Groceries');

  dropbox.offline = true;
  await o.context.setOffline(true);
  await deleteOpenList(o.page);
  await expect(navNote(o.page, 'Groceries')).toHaveCount(0);
  await o.page.waitForTimeout(500);
  expect(dropbox.fileContaining('Milk')).toBeTruthy();
  dropbox.offline = false;
  await o.context.setOffline(false);

  await expect.poll(() => dropbox.fileContaining('Milk')).toBeFalsy();
  await o.page.reload();
  await o.page.waitForTimeout(1500);
  await expect(navNote(o.page, 'Groceries')).toHaveCount(0);
});

test('undoing a delete brings the list back for good', async ({ browser }) => {
  const dropbox = newDropbox();
  const o = await openAsCloudUser(browser, dropbox);
  await createChecklist(o.page, 'Groceries', ['Milk']);
  await expect.poll(() => dropbox.fileContaining('Milk')).toBeTruthy();
  await o.page.reload();
  await openList(o.page, 'Groceries');
  await deleteOpenList(o.page);
  await expect.poll(() => dropbox.fileContaining('Milk')).toBeFalsy();
  await o.page.getByRole('status').getByRole('button', { name: 'Undo' }).click();
  await expect.poll(() => dropbox.fileContaining('Milk')).toBeTruthy();
  await o.page.reload();
  await o.page.waitForTimeout(1500);
  await openList(o.page, 'Groceries');
  await expectItems(o.page, ['Milk']);
});

test('an edit waiting to be uploaded does not move the list out of its collection on reload', async ({ browser }) => {
  const dropbox = newDropbox();
  const o = await openAsCloudUser(browser, dropbox);
  await createCollection(o.page, 'Trip');
  await createChecklist(o.page, 'Packing', ['Socks']);
  await expect.poll(() => [...dropbox.files().keys()]).toContain('/Samlist/Trip/Packing.md');
  await o.page.waitForTimeout(1000);
  dropbox.failNext('files/upload', 503, 1);
  await addItem(o.page, 'Hat');
  await o.page.waitForTimeout(1500);
  await o.page.reload();
  await expect.poll(() => dropbox.fileContaining('Hat')).toBeTruthy();
  expect([...dropbox.files().keys()].filter((p) => p.endsWith('.md'))).toEqual(['/Samlist/Trip/Packing.md']);
});

test('the color of a collection survives a reload', async ({ browser }) => {
  const dropbox = newDropbox();
  const o = await openAsCloudUser(browser, dropbox);
  await createCollection(o.page, 'Trip');
  await o.page.getByTestId('collection-color-sky').click();
  const color = () => o.page.evaluate(() => JSON.parse(localStorage.getItem('samlist_drive_cache_collections_v1') ?? '[]')[0]?.color);
  await expect.poll(color).toBe('sky');
  await o.page.reload();
  await o.page.waitForTimeout(2000);
  expect(await color()).toBe('sky');
});

test('an edit saved while a slow refresh is running is not rolled back, for anyone', async ({ browser }) => {
  const dropbox = newDropbox();
  const o = await openAsCloudUser(browser, dropbox);
  await createChecklist(o.page, 'Groceries', ['Milk']);
  const url = await createShareLink(o.page);
  await expect.poll(() => dropbox.fileContaining('Milk')).toBeTruthy();
  await o.page.reload();
  await openList(o.page, 'Groceries');
  await o.page.waitForTimeout(1500);

  const release = dropbox.hold('files/download');
  await o.page.reload();
  await openList(o.page, 'Groceries');
  await addItem(o.page, 'Bread');
  await expect.poll(() => dropbox.fileContaining('Bread')).toBeTruthy();
  await o.page.waitForTimeout(500);
  release();
  await o.page.waitForTimeout(2500);
  await expectItems(o.page, ['Milk', 'Bread']);
  const g = await openAsGuest(browser);
  await g.page.goto(url);
  await expectItems(g.page, ['Milk', 'Bread']);
});

test('a list made or deleted while a slow refresh is running stays that way', async ({ browser }) => {
  const dropbox = newDropbox();
  const o = await openAsCloudUser(browser, dropbox);
  await createChecklist(o.page, 'Groceries', ['Milk']);
  await expect.poll(() => dropbox.fileContaining('Milk')).toBeTruthy();
  await o.page.reload();
  await o.page.waitForTimeout(1500);

  const release = dropbox.hold('files/download');
  await o.page.reload();
  await openList(o.page, 'Groceries');
  await deleteOpenList(o.page);
  await expect.poll(() => dropbox.fileContaining('Milk')).toBeFalsy();
  await createChecklist(o.page, 'Hardware', ['Nails']);
  await expect.poll(() => dropbox.fileContaining('Nails')).toBeTruthy();
  await o.page.waitForTimeout(500);
  release();
  await o.page.waitForTimeout(2000);
  await expect(navNote(o.page, 'Groceries')).toHaveCount(0);
  await expect(navNote(o.page, 'Hardware')).toHaveCount(1);
});

test('titles with characters a file name cannot have, very long ones and case changes survive a reload', async ({ browser }) => {
  const dropbox = newDropbox();
  const o = await openAsCloudUser(browser, dropbox);
  const long = 'A title that is a good deal longer than eighty characters keeps every one of its words on Dropbox too';
  await createChecklist(o.page, 'Mat/dryck: v. 51?', ['Milk']);
  await createChecklist(o.page, long, ['Bread']);
  await createChecklist(o.page, 'hardware', ['Nails']);
  await expect.poll(() => [...dropbox.files().keys()]).toContain('/Samlist/hardware.md');
  await o.page.getByTestId('list-title').fill('Hardware');
  await expect.poll(() => [...dropbox.files().keys()]).toContain('/Samlist/Hardware.md');

  await o.page.reload();
  await o.page.waitForTimeout(1500);
  for (const title of ['Mat/dryck: v. 51?', long, 'Hardware']) await expect(navNote(o.page, title)).toHaveCount(1);
  expect([...dropbox.files().keys()].filter((p) => p.endsWith('.md'))).toHaveLength(3);
});

test('a collection renamed or deleted, and a list moved, without a connection stays that way', async ({ browser }) => {
  const dropbox = newDropbox();
  const o = await openAsCloudUser(browser, dropbox);
  o.page.on('dialog', (d) => void d.accept().catch(() => {}));
  const mdFiles = () => [...dropbox.files().keys()].filter((p) => p.endsWith('.md')).sort();
  await createCollection(o.page, 'Trip');
  await createChecklist(o.page, 'Packing', ['Socks']);
  await expect.poll(mdFiles).toEqual(['/Samlist/Trip/Packing.md']);
  await o.page.goto('/');
  await createCollection(o.page, 'Work');
  await createChecklist(o.page, 'Agenda', ['Intro']);
  await expect.poll(mdFiles).toEqual(['/Samlist/Trip/Packing.md', '/Samlist/Work/Agenda.md']);
  await o.page.reload();
  await o.page.waitForTimeout(1500);

  // The session runs out: changes are still possible
  await o.page.evaluate(() => {
    const s = JSON.parse(localStorage.getItem('samlist_drive_session_v1')!);
    localStorage.setItem('e2e_session', JSON.stringify(s));
    localStorage.setItem('samlist_drive_session_v1', JSON.stringify({ ...s, expiresAt: Date.now() - 1000, refreshToken: undefined }));
  });
  await o.page.goto('/');
  await expect(o.page.getByTestId('reconnect-banner')).toBeVisible();
  const store = (fn: string) =>
    o.page.evaluate(async (body) => {
      const ng = (window as any).ng;
      const store = ng.getComponent(document.querySelector('sl-root')).store;
      await new Function('store', `return (async () => { ${body} })()`)(store);
    }, fn);
  const find = `const note = (t) => store.notes().find((n) => n.title === t); const col = (t) => store.collections().find((c) => c.title === t);`;
  await store(`${find} await store.moveNoteToCollection(note('Agenda'), null);`);
  await store(`${find} await store.renameCollection(col('Work'), 'Office');`);
  await store(`${find} await store.deleteCollection(col('Trip'));`);
  expect(mdFiles()).toEqual(['/Samlist/Trip/Packing.md', '/Samlist/Work/Agenda.md']);

  await o.page.evaluate(() => localStorage.setItem('samlist_drive_session_v1', localStorage.getItem('e2e_session')!));
  await o.page.goto('/');
  await expect.poll(mdFiles).toEqual(['/Samlist/Agenda.md', '/Samlist/Packing.md']);
  await o.page.waitForTimeout(1500);
  await expect(o.page.getByTestId('nav-collection')).toHaveCount(1);
  await expect(o.page.getByTestId('nav-collection')).toContainText('Office');
  await expect(navNote(o.page, 'Packing')).toHaveCount(1);
  await expect(navNote(o.page, 'Agenda')).toHaveCount(1);
});

test('something still typed when leaving a list is added to that list', async ({ browser }) => {
  const dropbox = newDropbox();
  const o = await openAsCloudUser(browser, dropbox);
  await createChecklist(o.page, 'Groceries', ['Milk']);
  await o.page.getByTestId('add-item-input').fill('Half typed');
  await createChecklist(o.page, 'Hardware', ['Nails']);
  await expectItems(o.page, ['Nails']);
  await o.page.getByTestId('add-item-input').fill('Gone with the list');
  await deleteOpenList(o.page);
  await openList(o.page, 'Groceries');
  await expectItems(o.page, ['Milk', 'Half typed']);
  await expect(o.page.getByTestId('add-item-input')).toHaveValue('');
  await expect.poll(() => dropbox.fileContaining('Half typed')).toBeTruthy();

  // An upload giving the list its cloud id is not leaving it
  await o.page.getByTestId('add-item-input').fill('Still typing');
  await o.page.evaluate(() => window.dispatchEvent(new Event('focus')));
  await o.page.waitForTimeout(1500);
  await expect(o.page.getByTestId('add-item-input')).toHaveValue('Still typing');
  await expectItems(o.page, ['Milk', 'Half typed']);
});
