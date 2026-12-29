import { expect, type Page } from '@playwright/test';
import { test } from './fixtures';
import type { FakeCloud } from './fakes/fake-cloud';
import { FakeDrive } from './fakes/fake-drive';
import { FakeDropbox } from './fakes/fake-dropbox';
import { addItem, createChecklist, createList, createShareLink, expectItems, itemTexts, openAsCloudUser, openAsGuest, openList } from './support';

/** Nothing a user made may disappear, move or come back on its own, whatever the names, the network or the timing. */

const olivia = { displayName: 'Olivia Owner', email: 'olivia@example.test' };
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

/** As when you go to another tab and back */
async function switchTab(page: Page, away: boolean): Promise<void> {
  await page.evaluate((hidden) => {
    Object.defineProperty(document, 'hidden', { value: hidden, configurable: true });
    document.dispatchEvent(new Event('visibilitychange'));
  }, away);
}

const CLOUDS: [string, () => FakeCloud][] = [
  ['Dropbox', () => new FakeDropbox(olivia)],
  ['Google Drive', () => new FakeDrive(olivia)],
];

for (const [name, newCloud] of CLOUDS) {
  test.describe(name, () => {
    test('closing the page while a new list uploads does not make a second one', async ({ browser }) => {
      const cloud = newCloud();
      const o = await openAsCloudUser(browser, cloud);
      const release = cloud.hold('upload');
      await createChecklist(o.page, 'Food', ['Milk']);
      await expect.poll(() => cloud.files().size).toBe(1); // it is there, but the page never hears about it
      await o.page.close();
      release();

      const back = await o.context.newPage();
      await back.goto('/');
      await expect.poll(() => [...cloud.files().keys()]).toEqual(['/Samlist/Food.md']);
      await expect.poll(() => cloud.fileContaining('Milk')).toBeTruthy();
      await expect(back.getByTestId('nav-note')).toHaveCount(1);
      await openList(back, 'Food');
      await expectItems(back, ['Milk']);
    });

    test('a list whose upload got no answer is not uploaded twice, and an older empty list stays its own', async ({ browser }) => {
      const cloud = newCloud();
      const o = await openAsCloudUser(browser, cloud);
      await createChecklist(o.page, 'Food', []);
      await expect.poll(() => [...cloud.files().keys()]).toEqual(['/Samlist/Food.md']);
      await expect(o.page.getByTestId('note-pending-sync')).toHaveCount(0);

      const release = cloud.hold('upload');
      await createChecklist(o.page, 'Food', []);
      await expect.poll(() => cloud.files().size).toBe(2);
      await o.page.close();
      release();
      const back = await o.context.newPage();
      await back.goto('/');
      await expect(back.getByTestId('nav-note')).toHaveCount(2);
      await expect(back.getByTestId('note-pending-sync')).toHaveCount(0);
      expect(cloud.files().size).toBe(2);
    });

    test('Swedish letters and emoji in list and collection names reach the cloud and come back', async ({ browser }) => {
      const cloud = newCloud();
      const o = await openAsCloudUser(browser, cloud);
      await createCollection(o.page, 'Fjällresa');
      await createChecklist(o.page, 'Inköpslista 🛒', ['Mjölk']);
      await expect.poll(() => [...cloud.files().keys()]).toContain('/Samlist/Fjällresa/Inköpslista 🛒.md');

      const other = await openAsCloudUser(browser, cloud);
      await other.page.getByTestId('nav-collection').filter({ hasText: 'Fjällresa' }).click();
      await openList(other.page, 'Inköpslista 🛒');
      await expectItems(other.page, ['Mjölk']);
    });

    test('only lists that changed are downloaded again', async ({ browser }) => {
      const cloud = newCloud();
      const o = await openAsCloudUser(browser, cloud);
      for (const title of ['One', 'Två 🛒', 'Three']) await createChecklist(o.page, title, [`in ${title}`]);
      await expect.poll(() => cloud.fileContaining('in Three')).toBeTruthy();

      // Still open, it could merge its own version back into an edit made this soon after
      await o.context.close();
      const other = await openAsCloudUser(browser, cloud);
      await openList(other.page, 'One');
      const downloads: string[] = [];
      other.page.on('request', (r) => {
        const linkRecords = r.headers()['dropbox-api-arg']?.includes('.samlist-');
        if (r.method() !== 'OPTIONS' && !linkRecords && /alt=media|files\/download/.test(r.url())) downloads.push(r.url());
      });
      cloud.editElsewhere('/Samlist/Två 🛒.md', (c) => c.replace('in Två', 'changed elsewhere'));
      await other.page.reload();
      await openList(other.page, 'Två 🛒');
      await expectItems(other.page, ['changed elsewhere 🛒']);
      await openList(other.page, 'Three');
      await expectItems(other.page, ['in Three']);
      expect(downloads).toHaveLength(1);
    });

    test('looking at lists writes nothing to the cloud', async ({ browser }) => {
      const cloud = newCloud();
      const o = await openAsCloudUser(browser, cloud);
      for (const title of ['One', 'Two', 'Three']) await createChecklist(o.page, title, [`in ${title}`]);
      await expect.poll(() => cloud.fileContaining('in Three')).toBeTruthy();
      await o.context.close();

      const other = await openAsCloudUser(browser, cloud);
      const writes: string[] = [];
      other.page.on('request', (r) => {
        if (['POST', 'PATCH'].includes(r.method()) && /upload/.test(r.url())) writes.push(r.url());
      });
      for (const title of ['One', 'Two', 'Three', 'One']) {
        await openList(other.page, title);
        await expectItems(other.page, [`in ${title}`]);
      }
      // Longer than the wait before an edit is saved
      await other.page.waitForTimeout(1500);
      expect(writes).toEqual([]);
    });

    test('a new list never replaces an existing file with the same name', async ({ browser }) => {
      const cloud = newCloud();
      const o = await openAsCloudUser(browser, cloud);
      await createChecklist(o.page, 'Groceries', ['Milk']);
      await expect.poll(() => cloud.fileContaining('Milk')).toBeTruthy();

      // Made offline, so it is first uploaded when it already has its name
      cloud.offline = true;
      await o.context.setOffline(true);
      await createChecklist(o.page, 'Groceries', ['Nails']);
      await o.page.waitForTimeout(1200);
      cloud.offline = false;
      await o.context.setOffline(false);

      await expect.poll(() => cloud.fileContaining('Nails')).toBeTruthy();
      expect(cloud.fileContaining('Milk')).toBeTruthy();
      await o.page.reload();
      await expect(navNote(o.page, 'Groceries')).toHaveCount(2);
    });

    test('one list that cannot be read does not stop the others, and is not taken for deleted', async ({ browser }) => {
      const cloud = newCloud();
      const o = await openAsCloudUser(browser, cloud);
      await createChecklist(o.page, 'Groceries', ['Milk']);
      const url = await createShareLink(o.page);
      await expect.poll(() => cloud.fileContaining('Milk')).toBeTruthy();
      await o.page.reload();
      await o.page.waitForTimeout(1500);
      cloud.failNext('download', 503, 1);
      await o.page.reload();
      await o.page.waitForTimeout(3000);
      await expect(navNote(o.page, 'Groceries')).toHaveCount(1);
      const g = await openAsGuest(browser);
      await g.page.goto(url);
      await expectItems(g.page, ['Milk']);
    });

    test('undoing the delete of a shared list keeps its link working, on every device', async ({ browser }) => {
      const cloud = newCloud();
      const o = await openAsCloudUser(browser, cloud);
      await createChecklist(o.page, 'Groceries', ['Milk']);
      const url = await createShareLink(o.page);
      await expect.poll(() => cloud.fileContaining('Milk')).toBeTruthy();
      await o.page.waitForTimeout(2500); // link records saved
      const second = await openAsCloudUser(browser, cloud);
      await expect(navNote(second.page, 'Groceries')).toBeVisible();
      await second.page.waitForTimeout(1500);

      await deleteOpenList(o.page);
      await o.page.waitForTimeout(1500);
      expect(cloud.fileContaining('Milk')).toBeTruthy(); // the file stays while the delete can be undone
      await o.page.getByRole('status').getByRole('button', { name: 'Undo' }).click();
      await o.page.waitForTimeout(6500);
      expect(cloud.fileContaining('Milk')).toBeTruthy();
      await o.page.reload();
      await o.page.waitForTimeout(3000);
      await second.page.reload();
      await second.page.waitForTimeout(3000);

      const g = await openAsGuest(browser);
      await g.page.goto(url);
      await expectItems(g.page, ['Milk']);
      await addItem(g.page, 'Bread');
      await expect.poll(() => cloud.fileContaining('Bread'), { timeout: 40_000 }).toBeTruthy();
    });

    test('the cloud failing to list files leaves the lists and their share links alone', async ({ browser }) => {
      const cloud = newCloud();
      const o = await openAsCloudUser(browser, cloud);
      await createChecklist(o.page, 'Groceries', ['Milk']);
      const url = await createShareLink(o.page);
      await expect.poll(() => cloud.fileContaining('Milk')).toBeTruthy();
      await o.page.waitForTimeout(2000);

      cloud.failNext('list', 503, 5);
      await o.page.reload();
      await o.page.waitForTimeout(3000);
      await expect(navNote(o.page, 'Groceries')).toHaveCount(1);

      const g = await openAsGuest(browser);
      await g.page.goto(url);
      await expectItems(g.page, ['Milk']);
    });

    test('a list deleted offline stays deleted', async ({ browser }) => {
      const cloud = newCloud();
      const o = await openAsCloudUser(browser, cloud);
      await createChecklist(o.page, 'Groceries', ['Milk']);
      await expect.poll(() => cloud.fileContaining('Milk')).toBeTruthy();
      await o.page.reload();
      await openList(o.page, 'Groceries');

      cloud.offline = true;
      await o.context.setOffline(true);
      await deleteOpenList(o.page);
      await expect(navNote(o.page, 'Groceries')).toHaveCount(0);
      await o.page.waitForTimeout(500);
      expect(cloud.fileContaining('Milk')).toBeTruthy();
      cloud.offline = false;
      await o.context.setOffline(false);

      await expect.poll(() => cloud.fileContaining('Milk')).toBeFalsy();
      await o.page.reload();
      await o.page.waitForTimeout(1500);
      await expect(navNote(o.page, 'Groceries')).toHaveCount(0);
    });

    test('undoing a delete that already reached the cloud brings the list back for good', async ({ browser }) => {
      const cloud = newCloud();
      const o = await openAsCloudUser(browser, cloud);
      await createChecklist(o.page, 'Groceries', ['Milk']);
      await expect.poll(() => cloud.fileContaining('Milk')).toBeTruthy();
      await o.page.reload();
      await openList(o.page, 'Groceries');
      await deleteOpenList(o.page);
      await expect(navNote(o.page, 'Groceries')).toHaveCount(0);
      await switchTab(o.page, true); // may be about to close: deleted right away
      await expect.poll(() => cloud.fileContaining('Milk')).toBeFalsy();
      await switchTab(o.page, false);
      await o.page.getByRole('status').getByRole('button', { name: 'Undo' }).click();
      await expect.poll(() => cloud.fileContaining('Milk')).toBeTruthy();
      await o.page.reload();
      await o.page.waitForTimeout(1500);
      await openList(o.page, 'Groceries');
      await expectItems(o.page, ['Milk']);
    });

    test('an edit waiting to be uploaded does not move the list out of its collection on reload', async ({ browser }) => {
      const cloud = newCloud();
      const o = await openAsCloudUser(browser, cloud);
      await createCollection(o.page, 'Trip');
      await createChecklist(o.page, 'Packing', ['Socks']);
      await expect.poll(() => [...cloud.files().keys()]).toContain('/Samlist/Trip/Packing.md');
      await o.page.waitForTimeout(1000);
      cloud.failNext('upload', 503, 1);
      await addItem(o.page, 'Hat');
      await o.page.waitForTimeout(1500);
      await o.page.reload();
      await expect.poll(() => cloud.fileContaining('Hat')).toBeTruthy();
      expect([...cloud.files().keys()].filter((p) => p.endsWith('.md'))).toEqual(['/Samlist/Trip/Packing.md']);
    });

    test('the color of a collection survives a reload', async ({ browser }) => {
      const cloud = newCloud();
      const o = await openAsCloudUser(browser, cloud);
      await createCollection(o.page, 'Trip');
      await o.page.getByTestId('collection-color-sky').click();
      const color = () => o.page.evaluate(() => JSON.parse(localStorage.getItem('samlist_drive_cache_collections_v1') ?? '[]')[0]?.color);
      await expect.poll(color).toBe('sky');
      await o.page.reload();
      await o.page.waitForTimeout(2000);
      expect(await color()).toBe('sky');
    });

    test('an edit saved while a slow refresh is running is not rolled back, for anyone', async ({ browser }) => {
      const cloud = newCloud();
      const o = await openAsCloudUser(browser, cloud);
      await createChecklist(o.page, 'Groceries', ['Milk']);
      const url = await createShareLink(o.page);
      await expect.poll(() => cloud.fileContaining('Milk')).toBeTruthy();
      await o.page.reload();
      await openList(o.page, 'Groceries');
      await o.page.waitForTimeout(1500);

      const release = cloud.hold('download');
      await o.page.reload();
      await openList(o.page, 'Groceries');
      await addItem(o.page, 'Bread');
      await expect.poll(() => cloud.fileContaining('Bread')).toBeTruthy();
      await o.page.waitForTimeout(500);
      release();
      await o.page.waitForTimeout(2500);
      await expectItems(o.page, ['Milk', 'Bread']);
      const g = await openAsGuest(browser);
      await g.page.goto(url);
      await expectItems(g.page, ['Milk', 'Bread']);
    });

    test('a list made or deleted while a slow refresh is running stays that way', async ({ browser }) => {
      const cloud = newCloud();
      const o = await openAsCloudUser(browser, cloud);
      await createChecklist(o.page, 'Groceries', ['Milk']);
      await expect.poll(() => cloud.fileContaining('Milk')).toBeTruthy();
      await o.page.reload();
      await o.page.waitForTimeout(1500);

      const release = cloud.hold('download');
      await o.page.reload();
      await openList(o.page, 'Groceries');
      await deleteOpenList(o.page);
      await expect.poll(() => cloud.fileContaining('Milk')).toBeFalsy();
      await createChecklist(o.page, 'Hardware', ['Nails']);
      await expect.poll(() => cloud.fileContaining('Nails')).toBeTruthy();
      await o.page.waitForTimeout(500);
      release();
      await o.page.waitForTimeout(2000);
      await expect(navNote(o.page, 'Groceries')).toHaveCount(0);
      await expect(navNote(o.page, 'Hardware')).toHaveCount(1);
    });

    test('titles with characters a file name cannot have, very long ones and case changes survive a reload', async ({ browser }) => {
      const cloud = newCloud();
      const o = await openAsCloudUser(browser, cloud);
      const long = 'A title that is a good deal longer than eighty characters keeps every one of its words on Dropbox too';
      await createChecklist(o.page, 'Mat/dryck: v. 51?', ['Milk']);
      await createChecklist(o.page, long, ['Bread']);
      await createChecklist(o.page, 'hardware', ['Nails']);
      await expect.poll(() => [...cloud.files().keys()]).toContain('/Samlist/hardware.md');
      await o.page.getByTestId('list-title').fill('Hardware');
      await expect.poll(() => [...cloud.files().keys()]).toContain('/Samlist/Hardware.md');

      await o.page.reload();
      await o.page.waitForTimeout(1500);
      for (const title of ['Mat/dryck: v. 51?', long, 'Hardware']) await expect(navNote(o.page, title)).toHaveCount(1);
      expect([...cloud.files().keys()].filter((p) => p.endsWith('.md'))).toHaveLength(3);
    });

    test('a collection renamed or deleted, and a list moved, without a connection stays that way', async ({ browser }) => {
      const cloud = newCloud();
      const o = await openAsCloudUser(browser, cloud);
      o.page.on('dialog', (d) => void d.accept().catch(() => {}));
      const mdFiles = () => [...cloud.files().keys()].filter((p) => p.endsWith('.md')).sort();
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
      const cloud = newCloud();
      const o = await openAsCloudUser(browser, cloud);
      await createChecklist(o.page, 'Groceries', ['Milk']);
      await o.page.getByTestId('add-item-input').fill('Half typed');
      await createChecklist(o.page, 'Hardware', ['Nails']);
      await expectItems(o.page, ['Nails']);
      await o.page.getByTestId('add-item-input').fill('Gone with the list');
      await deleteOpenList(o.page);
      await openList(o.page, 'Groceries');
      await expectItems(o.page, ['Milk', 'Half typed']);
      await expect(o.page.getByTestId('add-item-input')).toHaveValue('');
      await expect.poll(() => cloud.fileContaining('Half typed')).toBeTruthy();

      // An upload giving the list its cloud id is not leaving it
      await o.page.getByTestId('add-item-input').fill('Still typing');
      await o.page.evaluate(() => window.dispatchEvent(new Event('focus')));
      await o.page.waitForTimeout(1500);
      await expect(o.page.getByTestId('add-item-input')).toHaveValue('Still typing');
      await expectItems(o.page, ['Milk', 'Half typed']);
    });

    test('an edit to a list that was deleted elsewhere is not lost', async ({ browser }) => {
      const cloud = newCloud();
      const o = await openAsCloudUser(browser, cloud);
      await createChecklist(o.page, 'Groceries', ['Milk']);
      await expect.poll(() => cloud.fileContaining('Milk')).toBeTruthy();
      await o.page.waitForTimeout(1500);
      cloud.deleteElsewhere('/Samlist/Groceries.md');
      await addItem(o.page, 'Bread');
      await expect.poll(() => cloud.fileContaining('Bread')).toBeTruthy();
      await o.page.reload();
      await o.page.waitForTimeout(1500);
      await openList(o.page, 'Groceries');
      await expectItems(o.page, ['Milk', 'Bread']);
    });

    test('a list changed here and on another device becomes one list with both changes', async ({ browser }) => {
      const cloud = newCloud();
      const o = await openAsCloudUser(browser, cloud);
      await createChecklist(o.page, 'Groceries', ['Milk', 'Ham']);
      await expect.poll(() => cloud.fileContaining('Ham')).toBeTruthy();
      // Within 3 s of a save, Google Drive leaves open whether the other device had seen Ham: it would then stay
      await o.page.waitForTimeout(3500);
      cloud.editElsewhere('/Samlist/Groceries.md', (c) => `${c.replace('- [ ] Ham\n', '').replace('- [ ] Ham', '').trimEnd()}\n- [ ] Eggs\n`);
      await addItem(o.page, 'Bread');
      const both = async () => (await itemTexts(o.page)).sort();
      await expect.poll(both).toEqual(['Bread', 'Eggs', 'Milk']);
      const file = () => (cloud.fileContaining('Milk') ?? '').split('\n').filter((l) => l.startsWith('- [')).sort();
      await expect.poll(file).toEqual(['- [ ] Bread', '- [ ] Eggs', '- [ ] Milk']);
      await o.page.reload();
      await openList(o.page, 'Groceries');
      await expect.poll(both).toEqual(['Bread', 'Eggs', 'Milk']);
    });

    test('text changed on both sides ends in a question, with neither version lost', async ({ browser }) => {
      const cloud = newCloud();
      const o = await openAsCloudUser(browser, cloud);
      await createList(o.page, 'text', 'Letter');
      const text = o.page.locator('.nx-doc-textarea');
      await text.fill('Dear Anna');
      await expect.poll(() => cloud.fileContaining('Dear Anna')).toBeTruthy();
      await o.page.waitForTimeout(1500);
      cloud.editElsewhere('/Samlist/Letter.md', (c) => c.replace('Dear Anna', 'Dear Eva'));
      await text.fill('Dear Anna and Bo');
      await expect(o.page.locator('.nx-banner-danger')).toBeVisible();
      expect(cloud.fileContaining('Dear Eva')).toBeTruthy();
      await text.fill('Dear Anna and Bo!');
      await o.page.waitForTimeout(2000);
      expect(cloud.fileContaining('Dear Eva')).toBeTruthy();
      await o.page.reload();
      await openList(o.page, 'Letter');
      await expect(text).toHaveValue('Dear Anna and Bo!');
      await expect(o.page.locator('.nx-banner-danger')).toBeVisible();
      expect(cloud.fileContaining('Dear Eva')).toBeTruthy();
    });

    test('two devices that come back online at the same moment: neither edit is lost', async ({ browser }) => {
      const cloud = newCloud();
      const o = await openAsCloudUser(browser, cloud);
      await createChecklist(o.page, 'Groceries', ['Milk']);
      await expect.poll(() => cloud.fileContaining('Milk')).toBeTruthy();
      const second = await openAsCloudUser(browser, cloud);
      await openList(second.page, 'Groceries');
      for (const [p, item] of [[o, 'Tea'], [second, 'Rice']] as const) {
        await p.context.setOffline(true);
        await addItem(p.page, item);
      }
      await o.page.waitForTimeout(1500);
      await Promise.all([o.context.setOffline(false), second.context.setOffline(false)]);

      const texts = (page: Page) =>
        page.evaluate(async () => {
          const store = (window as any).ng.getComponent(document.querySelector('sl-workspace-topbar')).store;
          await store.refreshDrive();
          const n = store.notes()[0];
          return n.conflictRemoteMarkdown ? 'has to choose' : n.rawMarkdown;
        });
      const complete = async () => {
        const all = [await texts(o.page), await texts(second.page)];
        return all.every((t) => t.includes('Tea') && t.includes('Rice'));
      };
      await expect.poll(complete, { timeout: 20_000 }).toBe(true);
    });

    test('another device that is behind does not undo what is in a new shared list', async ({ browser }) => {
      test.setTimeout(90_000);
      const cloud = newCloud();
      const anna = await openAsCloudUser(browser, cloud);
      await createChecklist(anna.page, 'Groceries', ['Tea', 'Ham']);
      const link = await createShareLink(anna.page);
      const guest = await openAsGuest(browser);
      await guest.page.goto(link);
      await addItem(guest.page, 'Milk');
      await expect.poll(() => cloud.files().get('/Samlist/Groceries.md')).toContain('Milk');
      await anna.page.waitForTimeout(3500); // no longer at the same moment
      // It saves what it has, with something new, before this one has refreshed for the first time
      cloud.editElsewhere('/Samlist/Groceries.md', (c) => c.replace('- [ ] Milk', '- [ ] Rice'));
      await anna.page.evaluate(() => (window as any).ng.getComponent(document.querySelector('sl-workspace-topbar')).store.refreshDrive());
      for (const p of [anna.page, guest.page]) await expect.poll(async () => (await itemTexts(p)).sort(), { timeout: 45_000 }).toEqual(['Ham', 'Milk', 'Rice', 'Tea']);
    });

    test('an edit that an older app version saves over at the same moment is put back', async ({ browser }) => {
      const cloud = newCloud();
      const o = await openAsCloudUser(browser, cloud);
      await createChecklist(o.page, 'Groceries', ['Milk']);
      await expect.poll(() => cloud.fileContaining('Milk')).toBeTruthy();
      await o.page.waitForTimeout(1500);

      await addItem(o.page, 'Tea');
      await expect.poll(() => cloud.fileContaining('Tea')).toBeTruthy();
      // Versions up to 1.8.0 upload what they have without looking at what is there
      cloud.editElsewhere('/Samlist/Groceries.md', (c) => c.replace('- [ ] Tea', '- [ ] Rice'));
      await expect(async () => {
        await o.page.evaluate(() => (window as any).ng.getComponent(document.querySelector('sl-workspace-topbar')).store.refreshDrive());
        const file = cloud.files().get('/Samlist/Groceries.md') ?? '';
        expect(file).toContain('Tea');
        expect(file).toContain('Rice');
      }).toPass({ timeout: 15_000 });
    });

    test('a delete is carried out when the undo time is over, also if the app is closed before that', async ({ browser }) => {
      const cloud = newCloud();
      const o = await openAsCloudUser(browser, cloud);
      await createChecklist(o.page, 'Groceries', ['Milk']);
      await createChecklist(o.page, 'Hardware', ['Nails']);
      await expect.poll(() => cloud.fileContaining('Milk') && cloud.fileContaining('Nails')).toBeTruthy();
      await o.page.waitForTimeout(1500);
      await deleteOpenList(o.page);
      await expect.poll(() => cloud.fileContaining('Nails')).toBeFalsy();
      await openList(o.page, 'Groceries');
      await deleteOpenList(o.page);
      await expect(navNote(o.page, 'Groceries')).toHaveCount(0);
      await o.page.reload();
      await expect.poll(() => cloud.fileContaining('Milk')).toBeFalsy();
      await expect(navNote(o.page, 'Groceries')).toHaveCount(0);
    });

    test('a delete the cloud refuses for now (too many requests) is not forgotten', async ({ browser }) => {
      const cloud = newCloud();
      const o = await openAsCloudUser(browser, cloud);
      await createChecklist(o.page, 'Groceries', ['Milk']);
      await expect.poll(() => cloud.fileContaining('Milk')).toBeTruthy();
      await o.page.waitForTimeout(1500);
      cloud.failNext('delete', name === 'Dropbox' ? 429 : 403);
      await deleteOpenList(o.page);
      await o.page.waitForTimeout(7000);
      expect(cloud.fileContaining('Milk')).toBeTruthy();
      await o.page.reload();
      await expect.poll(() => cloud.fileContaining('Milk')).toBeFalsy();
      await expect(navNote(o.page, 'Groceries')).toHaveCount(0);
    });

    test('deleting a collection keeps every list, also when it fails halfway', async ({ browser }) => {
      const cloud = newCloud();
      const o = await openAsCloudUser(browser, cloud);
      await createCollection(o.page, 'Trip');
      for (const t of ['One', 'Two', 'Three']) await createChecklist(o.page, t, [`Item ${t}`]);
      await expect.poll(() => cloud.files().has('/Samlist/Trip/Three.md') && cloud.fileContaining('Item Three')).toBeTruthy();
      await o.page.reload();
      await o.page.waitForTimeout(1500);
      cloud.failNext('move', 503, 1, 1);
      await o.page.evaluate(() => {
        const store = (window as any).ng.getComponent(document.querySelector('sl-root')).store;
        return store.deleteCollection(store.collections()[0]);
      });
      await o.page.waitForTimeout(1500);
      for (const t of ['One', 'Two', 'Three']) expect(cloud.fileContaining(`Item ${t}`)).toBeTruthy();
      await o.page.goto('/');
      await o.page.waitForTimeout(2500);
      await expect(o.page.getByTestId('nav-collection')).toHaveCount(0);
      for (const t of ['One', 'Two', 'Three']) {
        await expect(navNote(o.page, t)).toHaveCount(1);
        expect(cloud.files().has(`/Samlist/${t}.md`)).toBe(true);
      }
    });

    test('deleting a collection keeps a list another device just put in it', async ({ browser }) => {
      const cloud = newCloud();
      const a = await openAsCloudUser(browser, cloud);
      await createCollection(a.page, 'Trip');
      await createChecklist(a.page, 'One', ['Item One']);
      await expect.poll(() => cloud.files().has('/Samlist/Trip/One.md') && cloud.fileContaining('Item One')).toBeTruthy();
      const b = await openAsCloudUser(browser, cloud);
      await b.page.getByTestId('nav-collection').filter({ hasText: 'Trip' }).click();
      await expect(navNote(b.page, 'One')).toHaveCount(1);
      await b.page.waitForTimeout(1000);
      await createChecklist(b.page, 'Fresh', ['Item Fresh']);
      await expect.poll(() => cloud.files().has('/Samlist/Trip/Fresh.md') && cloud.fileContaining('Item Fresh')).toBeTruthy();
      await a.page.evaluate(() => {
        const store = (window as any).ng.getComponent(document.querySelector('sl-root')).store;
        return store.deleteCollection(store.collections()[0]);
      });
      await a.page.waitForTimeout(1500);
      expect(cloud.fileContaining('Item One')).toBeTruthy();
      expect(cloud.fileContaining('Item Fresh')).toBeTruthy();
      await a.page.goto('/');
      await expect(navNote(a.page, 'Fresh')).toHaveCount(1);
    });

    test('a list moved while the cloud is having trouble ends up where it was put', async ({ browser }) => {
      const cloud = newCloud();
      const o = await openAsCloudUser(browser, cloud);
      await createCollection(o.page, 'Trip');
      await createChecklist(o.page, 'Packing', ['Socks']);
      await expect.poll(() => cloud.files().has('/Samlist/Trip/Packing.md')).toBe(true);
      await o.page.waitForTimeout(1500);
      cloud.offline = true;
      await o.page.evaluate(() => {
        const store = (window as any).ng.getComponent(document.querySelector('sl-root')).store;
        return store.moveNoteToCollection(store.notes()[0], null);
      });
      cloud.offline = false;
      cloud.failNext('get', 503, 1); // and the first try after that fails halfway
      await o.page.goto('/');
      await o.page.waitForTimeout(2000);
      await o.page.goto('/');
      await expect.poll(() => cloud.files().has('/Samlist/Packing.md')).toBe(true);
      await expect(navNote(o.page, 'Packing')).toHaveCount(1);
    });

    test('something half typed is added on phones and on the board too', async ({ browser }) => {
      const cloud = newCloud();
      const o = await openAsCloudUser(browser, cloud);
      await createChecklist(o.page, 'Groceries', ['Milk']);
      await expect.poll(() => cloud.fileContaining('Milk')).toBeTruthy();
      await o.page.setViewportSize({ width: 390, height: 800 });
      await o.page.goto('/');
      await navNote(o.page, 'Groceries').click();
      await o.page.getByTestId('add-item-input').fill('From the phone');
      await o.page.goBack();
      await expect.poll(() => cloud.fileContaining('From the phone')).toBeTruthy();
    });
  });
}

test('Google Drive: when the hour is over, one tap reconnects and brings everything up to date', async ({ browser }) => {
  const drive = new FakeDrive(olivia);
  const o = await openAsCloudUser(browser, drive);
  await createCollection(o.page, 'Trip');
  await createChecklist(o.page, 'Packing', ['Socks']);
  await expect.poll(() => drive.fileContaining('Socks')).toBeTruthy();
  await o.page.waitForTimeout(1500);

  drive.token = 'second-hour';
  await addItem(o.page, 'Hat');
  await expect(o.page.getByTestId('reconnect-banner')).toBeVisible();
  await addItem(o.page, 'Gloves');
  expect(drive.fileContaining('Hat')).toBeFalsy();
  await o.page.getByTestId('reconnect-cloud').click();
  await expect.poll(() => drive.fileContaining('Gloves')).toBeTruthy();
  await expect(o.page.getByTestId('reconnect-banner')).toHaveCount(0);
  expect([...drive.files().keys()].filter((p) => p.endsWith('.md'))).toEqual(['/Samlist/Trip/Packing.md']);
  await expectItems(o.page, ['Socks', 'Hat', 'Gloves']);
});

test('Google Drive: a list missing from a listing is only gone when its file is', async ({ browser }) => {
  const cloud = new FakeDrive(olivia);
  const o = await openAsCloudUser(browser, cloud);
  await createChecklist(o.page, 'Brand new', ['Milk']);
  await createChecklist(o.page, 'Old', ['Soap']);
  await expect.poll(() => cloud.fileContaining('Soap')).toBeTruthy();
  await expect.poll(() => cloud.fileContaining('Milk')).toBeTruthy();

  cloud.unlisted.add('Brand new.md');
  cloud.deleteElsewhere('/Samlist/Old.md');
  await o.page.reload();
  await expect(navNote(o.page, 'Old')).toHaveCount(0);
  await openList(o.page, 'Brand new');
  await expectItems(o.page, ['Milk']);

  cloud.deleteElsewhere('/Samlist/Brand new.md');
  await o.page.reload();
  await expect(navNote(o.page, 'Brand new')).toHaveCount(0);
});

test('Drive: a list an older version uploaded twice is there once, and stays deleted', async ({ browser }) => {
  const drive = new FakeDrive(olivia);
  const o = await openAsCloudUser(browser, drive);
  await createChecklist(o.page, 'Snacks', ['Egg']);
  await expect.poll(() => drive.fileContaining('Egg')).toBeTruthy();
  drive.addTwin('/Samlist/Snacks.md', '<!-- samlist:type=checklist -->\n', '2026-01-01T10:00:00.000Z');
  const other = await openAsCloudUser(browser, drive);
  await expect(navNote(other.page, 'Snacks')).toHaveCount(1);
  await openList(other.page, 'Snacks');
  await expectItems(other.page, ['Egg']);
  await deleteOpenList(other.page);
  await expect.poll(() => drive.files().size, { timeout: 15_000 }).toBe(0);
  await other.page.reload();
  await expect(navNote(other.page, 'Snacks')).toHaveCount(0);
});
