import { devices, expect } from '@playwright/test';
import { test } from './fixtures';
import { FakeDrive } from './fakes/fake-drive';
import { FakeDropbox } from './fakes/fake-dropbox';
import {
  addItem,
  createChecklist,
  createShareLink,
  expectItems,
  itemTexts,
  openAsCloudUser,
  openAsGuest,
  openList,
  showDone,
} from './support';

const owner = () => new FakeDropbox({ displayName: 'Olivia Owner', email: 'olivia@example.test' });

test('a guest opens a share link and both see each other’s edits', { tag: '@safari' }, async ({ browser }) => {
  const ownerCloud = owner();
  const o = await openAsCloudUser(browser, ownerCloud);
  await createChecklist(o.page, 'Groceries', ['Milk', 'Bread']);
  const url = await createShareLink(o.page);

  const guest = await openAsGuest(browser);
  await guest.page.goto(url);
  await expect(guest.page.getByTestId('list-title')).toHaveValue('Groceries');
  await expectItems(guest.page, ['Milk', 'Bread']);

  await addItem(guest.page, 'Eggs');
  await expectItems(o.page, ['Milk', 'Bread', 'Eggs']);
  // The owner's copy in their own cloud gets the guest's edit too
  await expect.poll(() => ownerCloud.fileContaining('Eggs')).toBeTruthy();

  await addItem(o.page, 'Butter');
  await expectItems(guest.page, ['Milk', 'Bread', 'Eggs', 'Butter']);
});

test('edits made offline by one person merge with everyone else’s', async ({ browser }) => {
  const o = await openAsCloudUser(browser, owner());
  await createChecklist(o.page, 'Trip', ['Tent', 'Stove', 'Map']);
  const url = await createShareLink(o.page);
  const alice = await openAsGuest(browser);
  const bob = await openAsGuest(browser);
  await alice.page.goto(url);
  await bob.page.goto(url);
  await expectItems(bob.page, ['Tent', 'Stove', 'Map']);

  await bob.context.setOffline(true);
  await addItem(bob.page, 'Torch');
  await bob.page.getByRole('checkbox', { name: 'Stove' }).click();

  await addItem(alice.page, 'Matches');
  await expectItems(o.page, ['Tent', 'Stove', 'Map', 'Matches']);

  await bob.context.setOffline(false);
  // Nothing lost: Alice's and Bob's additions both kept, Bob's tick kept
  for (const p of [o.page, alice.page, bob.page]) {
    await showDone(p);
    await expect.poll(async () => (await itemTexts(p)).sort()).toEqual(['Map', 'Matches', 'Stove', 'Tent', 'Torch']);
    await expect(p.getByRole('checkbox', { name: 'Stove' })).toHaveAttribute('aria-checked', 'true');
  }
});

test('the owner opening their own link opens their list instead of a copy', async ({ browser }) => {
  const o = await openAsCloudUser(browser, owner());
  await createChecklist(o.page, 'Chores', ['Dishes']);
  const url = await createShareLink(o.page);

  await o.page.goto(url);
  await expect(o.page.getByTestId('list-title')).toHaveValue('Chores');
  await expect(o.page.getByTestId('nav-note').filter({ hasText: 'Chores' })).toHaveCount(1);
  await expect(o.page.getByTestId('leave-list')).toHaveCount(0);
});

test('when the owner stops sharing, guests keep a read-only copy they can remove', async ({ browser }) => {
  const o = await openAsCloudUser(browser, owner());
  await createChecklist(o.page, 'Party', ['Cake']);
  const url = await createShareLink(o.page);
  const guest = await openAsGuest(browser);
  await guest.page.goto(url);
  await expectItems(guest.page, ['Cake']);

  await o.page.getByTestId('open-share').click();
  await o.page.getByTestId('share-link-revoke').click();
  await expect(o.page.getByTestId('share-link-create')).toBeVisible();
  await o.page.keyboard.press('Escape');

  await expect(guest.page.getByTestId('share-revoked-banner')).toBeVisible();
  await expect(guest.page.getByTestId('add-item-input')).toHaveCount(0);
  await expectItems(guest.page, ['Cake']);

  await guest.page.getByTestId('share-revoked-remove').click();
  await expect(guest.page.getByTestId('nav-note').filter({ hasText: 'Party' })).toHaveCount(0);
  // The owner still has their list, as a normal editable list
  await expect(o.page.getByTestId('share-revoked-banner')).toHaveCount(0);
  await addItem(o.page, 'Candles');
  await expectItems(o.page, ['Cake', 'Candles']);

  // The dead link now explains itself to newcomers
  const late = await openAsGuest(browser);
  await late.page.goto(url);
  await expect(late.page.getByText(/no longer available/i)).toBeVisible();
});

test('a new link cuts off the old one', async ({ browser }) => {
  const o = await openAsCloudUser(browser, owner());
  await createChecklist(o.page, 'Book club', ['Chapter 1']);
  const oldUrl = await createShareLink(o.page);
  const early = await openAsGuest(browser);
  await early.page.goto(oldUrl);
  await expectItems(early.page, ['Chapter 1']);

  await o.page.getByTestId('open-share').click();
  await o.page.getByTestId('share-link-reset').click();
  await expect(o.page.getByTestId('share-link-url')).not.toHaveValue(oldUrl);
  const newUrl = await o.page.getByTestId('share-link-url').inputValue();
  await o.page.keyboard.press('Escape');

  await expect(early.page.getByTestId('share-revoked-banner')).toBeVisible();
  await expect(o.page.getByTestId('share-revoked-banner')).toHaveCount(0);
  const late = await openAsGuest(browser);
  await late.page.goto(newUrl);
  await expectItems(late.page, ['Chapter 1']);
  await addItem(late.page, 'Chapter 2');
  await expectItems(o.page, ['Chapter 1', 'Chapter 2']);
});

test('a guest leaving does not affect the owner or other guests', async ({ browser }) => {
  const o = await openAsCloudUser(browser, owner());
  await createChecklist(o.page, 'Garden', ['Seeds']);
  const url = await createShareLink(o.page);
  const leaver = await openAsGuest(browser);
  const stayer = await openAsGuest(browser);
  await leaver.page.goto(url);
  await stayer.page.goto(url);
  await expectItems(stayer.page, ['Seeds']);

  await leaver.page.getByTestId('leave-list').click();
  await expect(leaver.page.getByTestId('nav-note').filter({ hasText: 'Garden' })).toHaveCount(0);

  await addItem(stayer.page, 'Soil');
  await expectItems(o.page, ['Seeds', 'Soil']);
});

test('the owner’s other device knows the list is shared (records in their cloud)', async ({ browser }) => {
  const cloud = owner();
  const laptop = await openAsCloudUser(browser, cloud);
  await createChecklist(laptop.page, 'Weekly', ['Laundry']);
  const url = await createShareLink(laptop.page);
  // Records are written to the cloud shortly after a link change
  await expect.poll(() => cloud.files().has('/Samlist/.samlist-share-links.json')).toBe(true);

  const phone = await openAsCloudUser(browser, cloud);
  await openList(phone.page, 'Weekly');
  await phone.page.getByTestId('open-share').click();
  await expect(phone.page.getByTestId('share-link-url')).toHaveValue(url);
  await phone.page.keyboard.press('Escape');

  const guest = await openAsGuest(browser);
  await guest.page.goto(url);
  await addItem(guest.page, 'Ironing');
  await expectItems(phone.page, ['Laundry', 'Ironing']);
});

test('a guest without a cloud is told the list only lives in this browser', async ({ browser }) => {
  const o = await openAsCloudUser(browser, owner());
  await createChecklist(o.page, 'Notes', ['One']);
  const url = await createShareLink(o.page);

  const guest = await openAsGuest(browser);
  await guest.page.goto(url);
  const banner = guest.page.getByTestId('guest-connect-cloud-banner');
  await expect(banner).toBeVisible();
  await banner.getByRole('button', { name: 'Dismiss' }).click();
  await expect(banner).toBeHidden();
  await guest.page.reload();
  await expectItems(guest.page, ['One']);
  await expect(banner).toBeHidden();
});

test('a link without its key is rejected with an explanation', async ({ browser }) => {
  const o = await openAsCloudUser(browser, owner());
  await createChecklist(o.page, 'Secret', ['Hidden']);
  const url = await createShareLink(o.page);

  const guest = await openAsGuest(browser);
  await guest.page.goto(url.split('#')[0]);
  await expect(guest.page.getByText(/invalid share link/i)).toBeVisible();
});

test('deleting a shared list stops the link for guests', async ({ browser }) => {
  const o = await openAsCloudUser(browser, owner());
  await createChecklist(o.page, 'Old plans', ['Idea']);
  const url = await createShareLink(o.page);
  const guest = await openAsGuest(browser);
  await guest.page.goto(url);
  await expectItems(guest.page, ['Idea']);

  await o.page.getByTestId('list-settings').click();
  o.page.once('dialog', (d) => expect(d.message()).toContain('It also stops being shared with the others.'));
  await o.page.getByTestId('delete-list').click();
  // After the undo window the link is revoked; the guest keeps a read-only copy
  await expect(guest.page.getByTestId('share-revoked-banner')).toBeVisible({ timeout: 20_000 });
});

test('pinning and archiving stay personal', async ({ browser }) => {
  const cloud = owner();
  const o = await openAsCloudUser(browser, cloud);
  await createChecklist(o.page, 'Mine to archive', ['A']);
  const url = await createShareLink(o.page);
  const guest = await openAsGuest(browser);
  await guest.page.goto(url);
  await expectItems(guest.page, ['A']);

  await guest.page.getByTestId('pin-list').click();
  await addItem(guest.page, 'B');
  await expectItems(o.page, ['A', 'B']);
  // The guest's pin did not pin the owner's list
  await expect.poll(() => cloud.fileContaining('- [ ] B') ?? '').toContain('- [ ] B');
  expect(cloud.fileContaining('- [ ] B')).not.toContain('pinned=true');
  await expect(o.page.getByTestId('pin-list')).not.toHaveClass(/active/);

  await o.page.getByTestId('list-settings').click();
  await o.page.getByTestId('archive-list').click();
  await expect.poll(() => cloud.fileContaining('- [ ] B') ?? '').toContain('archived=true');
  await addItem(guest.page, 'C');
  // The owner's next sync brings in the guest's edit and keeps their own archive choice
  await o.page.reload();
  await expect.poll(() => cloud.fileContaining('- [ ] C') ?? '').toContain('archived=true');
  // The guest's copy is neither archived by the owner's choice nor un-pinned
  await expect(guest.page.getByText('This note is archived.')).toHaveCount(0);
  await expect(guest.page.getByTestId('pin-list')).toHaveClass(/active/);
});

test('a pin survives another of your devices that is behind', async ({ browser }) => {
  const cloud = owner();
  const laptop = await openAsCloudUser(browser, cloud);
  await createChecklist(laptop.page, 'Pinned one', ['A']);
  await createShareLink(laptop.page);
  await expect.poll(() => cloud.files().get('/Samlist/.samlist-share-links.json') ?? '').toContain('"owned"');
  const phone = await openAsCloudUser(browser, cloud);
  await openList(phone.page, 'Pinned one');
  await expect(phone.page.getByTestId('list-item')).toHaveCount(1);

  // The phone misses an item and the pin, and hears of them from the cloud first
  await phone.context.setOffline(true);
  await addItem(laptop.page, 'B');
  await laptop.page.getByTestId('pin-list').click();
  await expect.poll(() => cloud.fileContaining('- [ ] B') ?? '').toContain('pinned=true');
  await phone.context.route(/\/share\//, (route) => (route.request().method() === 'PUT' ? route.abort() : route.continue()));
  await phone.context.setOffline(false);
  await expectItems(phone.page, ['A', 'B']);
  await expect(phone.page.getByTestId('pin-list')).toHaveClass(/active/);
  await addItem(phone.page, 'C');
  await expect.poll(() => cloud.fileContaining('- [ ] C') ?? '').toContain('pinned=true');
});

test('an already-open second device reuses the link instead of making another', async ({ browser }) => {
  const cloud = owner();
  const laptop = await openAsCloudUser(browser, cloud);
  await createChecklist(laptop.page, 'Two devices', ['X']);
  // Wait for the list to reach the cloud, then open the phone before any link exists
  await expect.poll(() => cloud.fileContaining('- [ ] X')).toBeTruthy();
  const phone = await openAsCloudUser(browser, cloud);
  await openList(phone.page, 'Two devices');

  const url = await createShareLink(laptop.page);
  await expect.poll(() => cloud.files().get('/Samlist/.samlist-share-links.json') ?? '').toContain('"owned"');
  expect(await createShareLink(phone.page)).toBe(url);
});

test('on a phone, opening a link shows the shared list', async ({ browser }) => {
  const o = await openAsCloudUser(browser, owner());
  await createChecklist(o.page, 'Pocket list', ['Keys']);
  const url = await createShareLink(o.page);

  const context = await browser.newContext({ ...devices['Pixel 7'] });
  const page = await context.newPage();
  await page.goto(url);
  await expect(page.getByTestId('list-title')).toHaveValue('Pocket list');
  await expectItems(page, ['Keys']);
});

test('a guest is told they joined, and both people editing the same item end up with one item', async ({ browser }) => {
  const o = await openAsCloudUser(browser, owner());
  await createChecklist(o.page, 'Groceries', ['milk', 'eggs']);
  const url = await createShareLink(o.page);
  const guest = await openAsGuest(browser);
  await guest.page.goto(url);
  await expect(guest.page.getByText('You joined “Groceries”', { exact: false })).toBeVisible();
  await expectItems(guest.page, ['milk', 'eggs']);

  // Both reword "milk" while offline from each other
  await guest.context.setOffline(true);
  await o.context.setOffline(true);
  await guest.page.getByTestId('list-item').first().locator('textarea.nx-item-input').fill('milk (oat)');
  await o.page.getByTestId('list-item').first().locator('textarea.nx-item-input').fill('milk 2 liters');
  await o.page.keyboard.press('Tab');
  await guest.page.keyboard.press('Tab');
  await o.page.waitForTimeout(1200);
  await guest.page.waitForTimeout(1200);
  await o.context.setOffline(false);
  await o.page.waitForTimeout(2500);
  await guest.context.setOffline(false);

  // One "milk" item (the last person to sync wins), the same for both, nothing duplicated
  await expect.poll(() => itemTexts(guest.page), { timeout: 15_000 }).toEqual(['milk (oat)', 'eggs']);
  await expect.poll(() => itemTexts(o.page), { timeout: 15_000 }).toEqual(['milk (oat)', 'eggs']);
});

test('Focus / Board choice is remembered', async ({ browser }) => {
  const o = await openAsCloudUser(browser, owner());
  await o.page.getByTestId('view-board').click();
  await o.page.reload();
  await expect(o.page.getByTestId('view-board')).toHaveClass(/active/);
  await o.page.getByTestId('view-focus').click();
  await o.page.reload();
  await expect(o.page.getByTestId('view-focus')).toHaveClass(/active/);
});

test('a newly shared list keeps its link after the owner reloads (list gets its cloud id)', async ({ browser }) => {
  const o = await openAsCloudUser(browser, owner());
  await createChecklist(o.page, 'Fresh list', ['one']);
  const url = await createShareLink(o.page);
  const guest = await openAsGuest(browser);
  await guest.page.goto(url);
  await expectItems(guest.page, ['one']);

  await o.page.reload();
  await o.page.waitForTimeout(2500); // cloud refresh + share sync + orphan check
  await addItem(guest.page, 'two');
  await openList(o.page, 'Fresh list');
  await expectItems(o.page, ['one', 'two']);
  await expect(guest.page.getByTestId('share-revoked-banner')).toHaveCount(0);
  await addItem(o.page, 'three');
  await expectItems(guest.page, ['one', 'two', 'three']);
});

test('without a cloud you can start right away, and connecting later moves your lists into the cloud', async ({ browser }) => {
  const cloud = owner();
  const p = await openAsGuest(browser);
  await cloud.installForSignIn(p.context);
  await p.page.goto('/');
  await p.page.getByTestId('landing-start-local').click();
  await createChecklist(p.page, 'Packing', ['socks', 'charger']);
  await p.page.reload();
  await openList(p.page, 'Packing');
  await expectItems(p.page, ['socks', 'charger']);
  await expect(p.page.getByTestId('guest-connect-cloud-banner')).toBeVisible();

  await p.page.getByTestId('guest-connect-cloud').click();
  await p.page.getByTestId('cloud-choose-dropbox').click();
  await expect(p.page.getByTestId('new-list')).toBeVisible();
  await expect.poll(() => cloud.fileContaining('- [ ] charger') ?? '').toContain('- [ ] socks');
  await openList(p.page, 'Packing');
  await expectItems(p.page, ['socks', 'charger']);
  await expect(p.page.getByTestId('guest-connect-cloud-banner')).toHaveCount(0);
  // Exactly one copy
  expect([...cloud.files().values()].filter((c) => c.includes('charger'))).toHaveLength(1);
});

test('offline edits are marked as waiting and sync once back online', async ({ browser }) => {
  const cloud = owner();
  const o = await openAsCloudUser(browser, cloud);
  await createChecklist(o.page, 'Weekend', ['Coffee']);
  await expect.poll(() => cloud.fileContaining('Coffee')).toBeTruthy();
  await expect(o.page.getByTestId('note-pending-sync')).toHaveCount(0);

  await o.context.setOffline(true);
  await addItem(o.page, 'Croissants');
  await expect(o.page.getByTestId('offline-badge')).toContainText('1 change waiting');
  await expect(o.page.getByTestId('nav-note').filter({ hasText: 'Weekend' }).getByTestId('note-pending-sync')).toBeVisible();

  await o.context.setOffline(false);
  await expect.poll(() => cloud.fileContaining('Croissants')).toBeTruthy();
  await expect(o.page.getByTestId('note-pending-sync')).toHaveCount(0);
  await expect(o.page.getByTestId('offline-badge')).toHaveCount(0);
});

for (const [cloudName, newCloud] of [
  ['Dropbox', () => new FakeDropbox({ displayName: 'Olivia', email: 'olivia@example.test' })],
  ['Google Drive', () => new FakeDrive({ displayName: 'Olivia', email: 'olivia@example.test' })],
] as const) {
  test(`what a guest removed doesn't come back when the owner opens another device (${cloudName})`, async ({ browser }) => {
    const cloud = newCloud();
    const laptop = await openAsCloudUser(browser, cloud);
    await createChecklist(laptop.page, 'Groceries', ['Milk', 'Bread']);
    const url = await createShareLink(laptop.page);
    await expect.poll(() => cloud.fileContaining('Bread')).toBeTruthy();
    // The phone finds the link in the cloud too
    const roomId = new URL(url).pathname.split('/').pop()!;
    await expect.poll(() => cloud.fileContaining(roomId)).toBeTruthy();
    const phone = await openAsCloudUser(browser, cloud);
    await openList(phone.page, 'Groceries');
    const guest = await openAsGuest(browser);
    await guest.page.goto(url);
    await expectItems(guest.page, ['Milk', 'Bread']);

    // The laptop is put away; an item is added on the phone, and the phone put away too
    await laptop.context.setOffline(true);
    await addItem(phone.page, 'Eggs');
    await expectItems(guest.page, ['Milk', 'Bread', 'Eggs']);
    await expect.poll(() => cloud.fileContaining('Eggs')).toBeTruthy();
    await phone.context.close();
    await guest.page.getByRole('button', { name: 'Delete Eggs' }).click();
    await addItem(guest.page, 'Tea');
    await guest.page.waitForTimeout(1500);

    // The cloud still has the phone's version, the link a newer one
    await laptop.context.setOffline(false);
    await expectItems(laptop.page, ['Milk', 'Bread', 'Tea']);
    await laptop.page.waitForTimeout(4000);
    await expectItems(laptop.page, ['Milk', 'Bread', 'Tea']);
    await expectItems(guest.page, ['Milk', 'Bread', 'Tea']);
    await expect.poll(() => cloud.fileContaining('Tea')).not.toContain('Eggs');
  });
}
