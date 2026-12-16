import { expect, test } from '@playwright/test';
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

test('a guest opens a share link and both see each other’s edits', async ({ browser }) => {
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
